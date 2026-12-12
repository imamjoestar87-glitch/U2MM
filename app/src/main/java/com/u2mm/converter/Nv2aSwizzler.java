package com.u2mm.converter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

public class Nv2aSwizzler {

    public interface LogCallback {
        void onLog(String msg);
    }

    private static class TexInfo {
        int headerOffset;
        int dataOffset;
        int dataSize;
        int width;
        int height;
        int mipmaps;
        int format; // 0x12=P8, 0x15=ARGB8888, 0x31545844=DXT1, 0x33545844=DXT3, 0x35545844=DXT5
        String name;
    }

    public static byte[] convertPcBinToXbox(byte[] pcData, LogCallback logger) {
        byte[] out = pcData.clone();
        ByteBuffer buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);

        logger.onLog("[SCAN] Memindai chunk TPK EA (Size: " + out.length + " bytes)...");

        List<TexInfo> textures = new ArrayList<>();
        int pos = 0;

        // Scan seluruh file untuk mencari chunk Texture Header (0x33100002) & Data Payload (0x33200002)
        int currentPixelDataStart = -1;

        while (pos + 8 <= out.length) {
            int chunkId = buf.getInt(pos);
            int chunkSize = buf.getInt(pos + 4);

            if (chunkSize < 0 || pos + 8 + chunkSize > out.length) {
                pos += 4;
                continue;
            }

            // 0x80030000 = TPK Container, 0xB3300000 = Texture Pack
            if (chunkId == 0x80030000 || chunkId == 0xB3300000 || chunkId == 0x33100000 || chunkId == 0x33200000) {
                // Container chunk: masuk ke dalamnya
                pos += 8;
                continue;
            }

            // 0x33100002 = Texture Info Array (Setiap entri 124 bytes di NFSU2)
            if (chunkId == 0x33100002) {
                int entrySize = 124;
                int count = chunkSize / entrySize;
                logger.onLog("[TPK] Ditemukan " + count + " entri tekstur di offset 0x" + Integer.toHexString(pos));

                for (int i = 0; i < count; i++) {
                    int entryOff = pos + 8 + (i * entrySize);
                    TexInfo info = new TexInfo();
                    info.headerOffset = entryOff;

                    // Baca nama tekstur (biasanya di akhir struct 124-byte, offset +96 panjang 24 byte)
                    byte[] nameBytes = new byte[24];
                    System.arraycopy(out, entryOff + 96, nameBytes, 0, 24);
                    info.name = new String(nameBytes).trim().replaceAll("[^a-zA-Z0-9_\\-]", "");

                    info.dataOffset = buf.getInt(entryOff + 32);
                    info.dataSize = buf.getInt(entryOff + 40);
                    info.width = Short.toUnsignedInt(buf.getShort(entryOff + 48));
                    info.height = Short.toUnsignedInt(buf.getShort(entryOff + 50));
                    info.mipmaps = Byte.toUnsignedInt(out[entryOff + 54]);
                    info.format = buf.getInt(entryOff + 60);

                    // Flag Xbox Swizzle bit di offset +56 (bit 0x01 / platform flag)
                    byte flags = out[entryOff + 56];
                    out[entryOff + 56] = (byte) (flags | 0x01);

                    textures.add(info);
                }
            }

            // 0x33200002 = Raw Texture Data Payload (biasanya diawali padding 128-byte alignment)
            if (chunkId == 0x33200002) {
                // Cari awal data setelah alignment padding (0x00 / 0x11)
                int dataStart = pos + 8;
                while (dataStart < pos + 8 + chunkSize && (dataStart % 128 != 0)) {
                    dataStart++;
                }
                currentPixelDataStart = dataStart;
                logger.onLog("[DATA] Blok pixel ditemukan di offset 0x" + Integer.toHexString(currentPixelDataStart));
            }

            pos += 8 + chunkSize;
        }

        if (textures.isEmpty() || currentPixelDataStart == -1) {
            logger.onLog("[WARN] Struktur TPK standar tidak ditemukan atau file sudah ter-swizzle.");
            return out;
        }

        int convertedCount = 0;
        for (TexInfo tex : textures) {
            int absOffset = currentPixelDataStart + tex.dataOffset;
            if (absOffset + tex.dataSize > out.length || tex.width == 0 || tex.height == 0) {
                logger.onLog("[SKIP] " + tex.name + " (offset/dimensi tidak valid)");
                continue;
            }

            logger.onLog(String.format("[SWIZZLE] %s (%dx%d) fmt=0x%X...", tex.name, tex.width, tex.height, tex.format));
            swizzleTextureWithMipmaps(out, absOffset, tex.width, tex.height, Math.max(1, tex.mipmaps), tex.format);
            convertedCount++;
        }

        logger.onLog("[DONE] Berhasil mengonversi " + convertedCount + " tekstur ke format NV2A Xbox!");
        return out;
    }

    private static void swizzleTextureWithMipmaps(byte[] data, int offset, int width, int height, int mipCount, int format) {
        int curOffset = offset;
        int w = width;
        int h = height;

        for (int m = 0; m < mipCount; m++) {
            int mipBytes = calcMipSize(w, h, format);
            if (curOffset + mipBytes > data.length) break;

            byte[] linearMip = new byte[mipBytes];
            System.arraycopy(data, curOffset, linearMip, 0, mipBytes);

            byte[] swizzledMip;
            if (format == 0x31545844) { // DXT1 (8 bytes per 4x4 block)
                swizzledMip = swizzleBlockCompressed(linearMip, Math.max(1, w / 4), Math.max(1, h / 4), 8);
            } else if (format == 0x33545844 || format == 0x35545844) { // DXT3 / DXT5 (16 bytes per 4x4 block)
                swizzledMip = swizzleBlockCompressed(linearMip, Math.max(1, w / 4), Math.max(1, h / 4), 16);
            } else if (format == 0x15 || format == 0x00000015) { // ARGB8888 (4 bytes/pixel)
                swizzledMip = swizzleLinearPixels(linearMip, w, h, 4);
            } else if (format == 0x12 || format == 0x00000012) { // P8 Paletted (1 byte/pixel)
                swizzledMip = swizzleLinearPixels(linearMip, w, h, 1);
            } else {
                // Fallback 4 bpp
                swizzledMip = swizzleLinearPixels(linearMip, w, h, 4);
            }

            System.arraycopy(swizzledMip, 0, data, curOffset, mipBytes);
            curOffset += mipBytes;

            w = Math.max(1, w / 2);
            h = Math.max(1, h / 2);
        }
    }

    private static int calcMipSize(int w, int h, int format) {
        if (format == 0x31545844) { // DXT1
            return Math.max(1, w / 4) * Math.max(1, h / 4) * 8;
        } else if (format == 0x33545844 || format == 0x35545844) { // DXT3 / DXT5
            return Math.max(1, w / 4) * Math.max(1, h / 4) * 16;
        } else if (format == 0x12 || format == 0x00000012) { // P8
            return w * h;
        }
        return w * h * 4; // ARGB8888 default
    }

    // Morton Z-Order Swizzle untuk DXT (berbasis blok 4x4)
    private static byte[] swizzleBlockCompressed(byte[] src, int bw, int bh, int bytesPerBlock) {
        byte[] dst = new byte[src.length];
        for (int y = 0; y < bh; y++) {
            for (int x = 0; x < bw; x++) {
                int linearIdx = (y * bw + x) * bytesPerBlock;
                int swizzledIdx = morton2D(x, y, bw, bh) * bytesPerBlock;
                if (linearIdx + bytesPerBlock <= src.length && swizzledIdx + bytesPerBlock <= dst.length) {
                    System.arraycopy(src, linearIdx, dst, swizzledIdx, bytesPerBlock);
                }
            }
        }
        return dst;
    }

    // Morton Z-Order Swizzle untuk uncompressed pixel (ARGB8888 / P8)
    private static byte[] swizzleLinearPixels(byte[] src, int w, int h, int bpp) {
        byte[] dst = new byte[src.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int linearIdx = (y * w + x) * bpp;
                int swizzledIdx = morton2D(x, y, w, h) * bpp;
                if (linearIdx + bpp <= src.length && swizzledIdx + bpp <= dst.length) {
                    System.arraycopy(src, linearIdx, dst, swizzledIdx, bpp);
                }
            }
        }
        return dst;
    }

    // Menghitung indeks Morton Z-Order NV2A (mendukung dimensi non-square power-of-two seperti 512x256)
    private static int morton2D(int x, int y, int width, int height) {
        int idx = 0;
        int bit = 1;
        int xBit = 1;
        int yBit = 1;

        while (xBit < width || yBit < height) {
            if (xBit < width) {
                if ((x & xBit) != 0) idx |= bit;
                bit <<= 1;
                xBit <<= 1;
            }
            if (yBit < height) {
                if ((y & yBit) != 0) idx |= bit;
                bit <<= 1;
                yBit <<= 1;
            }
        }
        return idx;
    }
}
