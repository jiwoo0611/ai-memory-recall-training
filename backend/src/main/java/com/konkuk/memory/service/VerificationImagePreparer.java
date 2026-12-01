package com.konkuk.memory.service;

import com.drew.metadata.exif.*;
import com.konkuk.memory.dto.verification.QuestionVerificationRequest.PreparedImage;
import com.konkuk.memory.dto.verification.VerificationEvidenceDtos.PreparationStatus;
import org.springframework.stereotype.Service;
import javax.imageio.*;
import javax.imageio.stream.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.time.*;
import java.time.format.*;
import java.util.*;

@Service
public class VerificationImagePreparer {
    public static final String VERSION = "verification-image-v1";
    public static final int MAX_ORIGINAL_BYTES = 30 * 1024 * 1024;
    public static final long MAX_PIXELS = 40_000_000;
    public record ImageResult(PreparedImage image, String originalHash, String preparedHash, int orientation,
                              int originalWidth, int originalHeight, LocalDateTime exifTakenAt) {
        @Override public String toString() { return "ImageResult[REDACTED]"; }
    }
    public static final class PreparationException extends RuntimeException {
        private final PreparationStatus status;
        public PreparationException(PreparationStatus status) { super(status.name()); this.status = status; }
        public PreparationStatus status() { return status; }
    }
    public ImageResult prepare(byte[] bytes, String declaredType) {
        if (bytes == null || bytes.length == 0) throw error(PreparationStatus.IMAGE_INVALID);
        if (bytes.length > MAX_ORIGINAL_BYTES) throw error(PreparationStatus.IMAGE_TOO_LARGE);
        String format = signature(bytes);
        if (!(format.equals("png") ? "image/png" : "image/jpeg").equals(declaredType)) throw error(PreparationStatus.IMAGE_INVALID);
        BufferedImage decoded = null; BufferedImage scaled = null; BufferedImage oriented = null;
        try {
            var metadata = VerificationExifReader.read(bytes);
            var exif = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
            Integer orientation = exif == null ? 1 : exif.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
            if (exif != null && exif.hasErrors()) throw error(PreparationStatus.IMAGE_INVALID);
            if (orientation == null) orientation = 1;
            if (orientation < 1 || orientation > 8) throw error(PreparationStatus.IMAGE_INVALID);
            LocalDateTime takenAt = VerificationExifReader.originalLocalDateTime(metadata);
            int width, height;
            try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(in);
                if (!readers.hasNext()) throw error(PreparationStatus.IMAGE_INVALID);
                var reader = readers.next();
                try {
                    String actual = reader.getFormatName().toLowerCase(Locale.ROOT);
                    if (!(format.equals("png") ? actual.equals("png") : actual.equals("jpeg") || actual.equals("jpg"))) throw error(PreparationStatus.IMAGE_INVALID);
                    reader.setInput(in, true, true); width = reader.getWidth(0); height = reader.getHeight(0);
                    if (width < 1 || height < 1 || width > 20000 || height > 20000 || (long) width * height > MAX_PIXELS) throw error(PreparationStatus.IMAGE_TOO_LARGE);
                    boolean[] warning = {false}; reader.addIIOReadWarningListener((source, message) -> warning[0] = true);
                    var params = reader.getDefaultReadParam(); int sample = ImagePayloadOptimizer.sourceSubsampling(width, height);
                    params.setSourceSubsampling(sample, sample, 0, 0); decoded = reader.read(0, params);
                    if (decoded == null || warning[0]) throw error(PreparationStatus.IMAGE_INVALID);
                } finally { reader.dispose(); }
            }
            double scale = Math.min(1, (double) ImagePayloadOptimizer.MAX_DIMENSION / Math.max(decoded.getWidth(), decoded.getHeight()));
            scaled = render(decoded, Math.max(1, (int) Math.round(decoded.getWidth() * scale)), Math.max(1, (int) Math.round(decoded.getHeight() * scale)));
            oriented = orient(scaled, orientation);
            String outputFormat = format; byte[] output = encode(oriented, outputFormat);
            if (output.length > 2_000_000 && format.equals("png")) { outputFormat = "jpeg"; output = encode(oriented, outputFormat); }
            if (output.length > 2_000_000) throw error(PreparationStatus.IMAGE_TOO_LARGE);
            var prepared = new PreparedImage(outputFormat.equals("png") ? "image/png" : "image/jpeg", output);
            return new ImageResult(prepared, VerificationHash.sha256(bytes), VerificationHash.sha256(output), orientation, width, height, takenAt);
        } catch (PreparationException e) { throw e; }
        catch (OutOfMemoryError e) { throw error(PreparationStatus.IMAGE_TOO_LARGE); }
        catch (Exception e) { throw error(PreparationStatus.IMAGE_INVALID); }
        finally { if (oriented != null) oriented.flush(); if (scaled != null) scaled.flush(); if (decoded != null) decoded.flush(); }
    }
    private static String signature(byte[] b) {
        if (b.length >= 20 && (b[0] & 255) == 137 && b[1] == 80 && b[2] == 78 && b[3] == 71 && b[4] == 13 && b[5] == 10 && b[6] == 26 && b[7] == 10
                && Arrays.equals(Arrays.copyOfRange(b, b.length-12, b.length), new byte[]{0,0,0,0,73,69,78,68,(byte)174,66,96,(byte)130})) return "png";
        if (b.length >= 4 && (b[0] & 255) == 255 && (b[1] & 255) == 216 && (b[2] & 255) == 255 && (b[b.length - 2] & 255) == 255 && (b[b.length - 1] & 255) == 217) return "jpeg";
        throw error(PreparationStatus.IMAGE_INVALID);
    }
    private static BufferedImage render(BufferedImage in, int width, int height) {
        var result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB); var graphics = result.createGraphics();
        try { graphics.setColor(Color.WHITE); graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(in, 0, 0, width, height, null); } finally { graphics.dispose(); }
        return result;
    }
    static BufferedImage orient(BufferedImage in, int o) {
        int w = in.getWidth(), h = in.getHeight();
        var result = new BufferedImage(o >= 5 ? h : w, o >= 5 ? w : h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int dx = switch (o) { case 2,3 -> w-1-x; case 5,8 -> y; case 6,7 -> h-1-y; default -> x; };
            int dy = switch (o) { case 3,4 -> h-1-y; case 5,6 -> x; case 7,8 -> w-1-x; default -> y; };
            result.setRGB(dx, dy, in.getRGB(x, y));
        }
        return result;
    }
    private static byte[] encode(BufferedImage image, String format) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName(format).next();
        var out = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream); var params = writer.getDefaultWriteParam();
            if (format.equals("jpeg")) { params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT); params.setCompressionQuality(0.88f); }
            writer.write(null, new IIOImage(image, null, null), params); stream.flush();
        } finally { writer.dispose(); }
        return out.toByteArray();
    }
    private static PreparationException error(PreparationStatus status) { return new PreparationException(status); }
}
