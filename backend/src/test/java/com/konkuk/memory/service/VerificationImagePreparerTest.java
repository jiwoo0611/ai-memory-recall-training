package com.konkuk.memory.service;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import javax.imageio.ImageIO;
import java.io.*;
import java.awt.image.BufferedImage;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.konkuk.memory.service.VerificationPhase3Fixtures.*;
import static com.konkuk.memory.dto.verification.VerificationEvidenceDtos.PreparationStatus.*;

class VerificationImagePreparerTest {
    final VerificationImagePreparer preparer = new VerificationImagePreparer();
    @Test void alwaysReencodesAndHashesWithoutModifyingOriginal() throws Exception {
        byte[] original = jpegExif(1, "2026:01:02 03:04:05", true); byte[] saved = original.clone();
        var result = preparer.prepare(original, "image/jpeg");
        assertThat(original).containsExactly(saved); assertThat(result.originalHash()).isEqualTo(VerificationHash.sha256(original));
        assertThat(result.preparedHash()).isEqualTo(VerificationHash.sha256(result.image().bytes()));
        assertThat(result.exifTakenAt()).isEqualTo(java.time.LocalDateTime.of(2026,1,2,3,4,5));
        var metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(result.image().bytes()));
        assertThat(metadata.getFirstDirectoryOfType(GpsDirectory.class)).isNull();
        assertThat(metadata.getFirstDirectoryOfType(ExifSubIFDDirectory.class)).isNull();
        assertThat(result.preparedHash()).isNotEqualTo(result.originalHash());
    }
    @ParameterizedTest @ValueSource(ints = {1,2,3,4,5,6,7,8}) void handlesEveryExifOrientation(int orientation) throws Exception {
        var result = preparer.prepare(jpegExif(orientation, null, false), "image/jpeg");
        var image = ImageIO.read(new ByteArrayInputStream(result.image().bytes()));
        assertThat(image.getWidth()).isEqualTo(orientation >= 5 ? 4 : 6);
        assertThat(image.getHeight()).isEqualTo(orientation >= 5 ? 6 : 4);
        var pixels = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        for (int y=0;y<2;y++) for (int x=0;x<3;x++) pixels.setRGB(x,y,1+x+y*3);
        var transformed = VerificationImagePreparer.orient(pixels, orientation);
        int[] topLeft = switch (orientation) { case 2 -> new int[]{2,0}; case 3 -> new int[]{2,1}; case 4 -> new int[]{0,1};
            case 5 -> new int[]{0,0}; case 6 -> new int[]{1,0}; case 7 -> new int[]{1,2}; case 8 -> new int[]{0,2}; default -> new int[]{0,0}; };
        assertThat(transformed.getRGB(topLeft[0], topLeft[1]) & 0xffffff).isEqualTo(1);
    }
    @Test void resizesUnderPreparedImageContract() throws Exception {
        var result = preparer.prepare(png(2000, 1000), "image/png");
        var decoded = ImageIO.read(new ByteArrayInputStream(result.image().bytes()));
        assertThat(Math.max(decoded.getWidth(), decoded.getHeight())).isLessThanOrEqualTo(1280);
        assertThat(result.image().bytes().length).isLessThanOrEqualTo(2_000_000);
    }
    @Test void rejectsMimeMismatchAndTruncation() throws Exception {
        assertThatThrownBy(() -> preparer.prepare(png(1,1), "image/jpeg")).isInstanceOf(VerificationImagePreparer.PreparationException.class);
        byte[] valid = jpegExif(1,null,false);
        assertThatThrownBy(() -> preparer.prepare(Arrays.copyOf(valid, valid.length-5), "image/jpeg")).isInstanceOf(VerificationImagePreparer.PreparationException.class);
        assertThatThrownBy(() -> preparer.prepare(new byte[]{(byte)137,80,78,71,13,10,26,10}, "image/png")).isInstanceOf(VerificationImagePreparer.PreparationException.class);
    }
    @Test void rejectsInvalidOrientation() throws Exception {
        assertThatThrownBy(() -> preparer.prepare(jpegExif(9,null,false), "image/jpeg")).isInstanceOf(VerificationImagePreparer.PreparationException.class);
    }
    @Test void rejectsOversizedCompressedInput() {
        assertThatThrownBy(() -> preparer.prepare(new byte[VerificationImagePreparer.MAX_ORIGINAL_BYTES+1], "image/png"))
                .isInstanceOfSatisfying(VerificationImagePreparer.PreparationException.class, e -> assertThat(e.status()).isEqualTo(IMAGE_TOO_LARGE));
    }
    @Test void rejectsPixelBombBeforeDecodingPixels() throws Exception {
        byte[] bytes = png(1,1); java.nio.ByteBuffer.wrap(bytes,16,8).putInt(7000).putInt(7000);
        var crc = new java.util.zip.CRC32(); crc.update(bytes,12,17); java.nio.ByteBuffer.wrap(bytes,29,4).putInt((int)crc.getValue());
        assertThatThrownBy(() -> preparer.prepare(bytes,"image/png"))
                .isInstanceOfSatisfying(VerificationImagePreparer.PreparationException.class, e -> assertThat(e.status()).isEqualTo(IMAGE_TOO_LARGE));
    }
    @Test void invalidExifDateIsNotInvented() throws Exception {
        assertThat(preparer.prepare(jpegExif(1,"2026:99:99 03:04:05",false),"image/jpeg").exifTakenAt()).isNull();
    }
}
