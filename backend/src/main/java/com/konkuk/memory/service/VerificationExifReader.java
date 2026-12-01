package com.konkuk.memory.service;

import com.drew.lang.ByteArrayReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifReader;
import java.util.*;
import java.util.zip.CRC32;

/** Extract only a bounded EXIF block. Never decompress PNG text/ICC or parse unrelated metadata. */
final class VerificationExifReader {
    private VerificationExifReader() {}
    static Metadata read(byte[] bytes) {
        byte[] tiff = null;
        if (bytes.length >= 8 && (bytes[0] & 255) == 137 && bytes[1] == 80) {
            for (int p = 8; p + 12 <= bytes.length;) {
                long size = unsigned(bytes, p);
                if (size > bytes.length - p - 12) throw new IllegalArgumentException("Invalid PNG chunk");
                int n = (int) size;
                if (bytes[p+4] == 'e' && bytes[p+5] == 'X' && bytes[p+6] == 'I' && bytes[p+7] == 'f') {
                    if (n > 65535 || tiff != null) throw new IllegalArgumentException("Invalid EXIF block");
                    var crc = new CRC32(); crc.update(bytes, p + 4, n + 4);
                    if (crc.getValue() != unsigned(bytes, p + 8 + n)) throw new IllegalArgumentException("Invalid EXIF checksum");
                    tiff = Arrays.copyOfRange(bytes, p + 8, p + 8 + n);
                }
                p += n + 12;
            }
        } else if (bytes.length >= 4 && (bytes[0] & 255) == 255 && (bytes[1] & 255) == 216) {
            int p = 2;
            while (p + 4 <= bytes.length) {
                if ((bytes[p++] & 255) != 255) throw new IllegalArgumentException("Invalid JPEG marker");
                while (p < bytes.length && (bytes[p] & 255) == 255) p++;
                if (p >= bytes.length) break;
                int marker = bytes[p++] & 255;
                if (marker == 0xda || marker == 0xd9) break;
                if (marker == 1 || marker >= 0xd0 && marker <= 0xd7) continue;
                int size = ((bytes[p] & 255) << 8) | (bytes[p+1] & 255); p += 2;
                if (size < 2 || size - 2 > bytes.length - p) throw new IllegalArgumentException("Invalid JPEG segment");
                if (marker == 0xe1 && size >= 8 && bytes[p] == 'E' && bytes[p+1] == 'x' && bytes[p+2] == 'i' && bytes[p+3] == 'f'
                        && bytes[p+4] == 0 && bytes[p+5] == 0) {
                    if (tiff != null) throw new IllegalArgumentException("Ambiguous EXIF blocks");
                    tiff = Arrays.copyOfRange(bytes, p + 6, p + size - 2);
                }
                p += size - 2;
            }
        } else throw new IllegalArgumentException("Unsupported image");
        var metadata = new Metadata();
        if (tiff != null) new ExifReader().extract(new ByteArrayReader(tiff), metadata);
        for (var directory : metadata.getDirectories()) if (directory.hasErrors()) throw new IllegalArgumentException("Malformed EXIF");
        return metadata;
    }
    private static long unsigned(byte[] bytes, int p) {
        return ((long) (bytes[p] & 255) << 24) | ((long) (bytes[p+1] & 255) << 16) | ((long) (bytes[p+2] & 255) << 8) | (bytes[p+3] & 255);
    }
    static java.time.LocalDateTime originalLocalDateTime(Metadata metadata) {
        var directory = metadata.getFirstDirectoryOfType(com.drew.metadata.exif.ExifSubIFDDirectory.class);
        String text = directory == null ? null : directory.getString(com.drew.metadata.exif.ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL);
        if (text == null) return null;
        try { return java.time.LocalDateTime.parse(text.strip(), java.time.format.DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT)); } catch (java.time.format.DateTimeParseException e) { return null; }
    }
}
