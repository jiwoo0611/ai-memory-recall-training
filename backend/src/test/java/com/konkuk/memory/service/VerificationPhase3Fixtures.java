package com.konkuk.memory.service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

final class VerificationPhase3Fixtures {
    static byte[] png(int w, int h) throws IOException {
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) image.setRGB(x, y, (x * 113 + y * 53) & 0xffffff);
        var out = new ByteArrayOutputStream(); ImageIO.write(image, "png", out); image.flush(); return out.toByteArray();
    }
    static byte[] jpegExif(int orientation, String date, boolean gps) throws IOException {
        var image = new BufferedImage(6, 4, BufferedImage.TYPE_INT_RGB); image.setRGB(0,0,0xff0000);
        var jpeg = new ByteArrayOutputStream(); ImageIO.write(image, "jpeg", jpeg);
        byte[] tiff = tiff(orientation, date, gps);
        var out = new ByteArrayOutputStream(); var data = new DataOutputStream(out);
        data.writeShort(0xffd8); data.writeShort(0xffe1); data.writeShort(tiff.length + 8);
        data.write("Exif\0\0".getBytes(StandardCharsets.US_ASCII)); data.write(tiff);
        data.write(jpeg.toByteArray(), 2, jpeg.size() - 2); return out.toByteArray();
    }
    static byte[] tiff(int orientation, String date, boolean gps) {
        var b = ByteBuffer.allocate(274).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8);
        b.position(8); b.putShort((short)(gps ? 3 : 2));
        entry(b, 0x0112, 3, 1, orientation); entry(b, 0x8769, 4, 1, 64);
        if (gps) entry(b, 0x8825, 4, 1, 128); b.putInt(0);
        b.position(64); b.putShort((short)(date == null ? 0 : 1));
        if (date != null) entry(b, 0x9003, 2, 20, 90); b.putInt(0);
        if (date != null) { b.position(90); b.put((date + "\0").getBytes(StandardCharsets.US_ASCII)); }
        if (gps) {
            b.position(128); b.putShort((short)5);
            entry(b, 0, 1, 4, 0x00000302); entry(b, 1, 2, 2, 'N'); entry(b, 2, 5, 3, 210);
            entry(b, 3, 2, 2, 'E'); entry(b, 4, 5, 3, 250); b.putInt(0);
            b.position(210); b.putInt(37).putInt(1).putInt(30).putInt(1).putInt(0).putInt(1);
            b.position(250); b.putInt(127).putInt(1).putInt(0).putInt(1).putInt(0).putInt(1);
        }
        return b.array();
    }
    private static void entry(ByteBuffer b, int tag, int type, int count, int value) { b.putShort((short)tag).putShort((short)type).putInt(count).putInt(value); }
}
