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
        int format;
        String name;
    }

    private static class TpkBlock {
        List<TexInfo> textures = new ArrayList<>();
        int pixelDataStart = -1;
        int pixelDataEnd = -1;
    }

    public static byte[] convertPcBinToXbox(byte[] pcData, LogCallback logger) {
        byte[] out = pcData.clone();
        ByteBuffer buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);

        logger.onLog("[SCAN] Memindai seluruh file (" + out.length + " bytes)...");

        List<TpkBlock> tpkBlocks = new ArrayList<>();
        scanChunksRecursive(out, buf, 0, out.length, tpkBlocks, logger);

        if (tpkBlocks.isEmpty()) {
            logger.onLog("[ERR] Tidak ada chunk TPK ditemukan. Cek apakah file terkompresi JDLZ/HUFF!");
            // Tampilkan 16 byte pertama dalam hex buat diagnosa kalau gagal
            StringBuilder hex = new StringBuilder("[HEX HEADER] ");
            for (int i = 0; i < Math.min(16, out.length); i++) {
                hex.append(String.format("%02X ", out[i]));
            }
            logger.onLog(hex.toString());
            return out;
        }

        logger.onLog("[INFO] Ditemukan " + tpkBlocks.size() + " grup TPK.");

        int totalConverted = 0;
        for (int bIdx = 0; bIdx < tpkBlocks.size(); bIdx++) {
            TpkBlock block = tpkBlocks.get(bIdx);
            if (block.textures.isEmpty() || block.pixelDataStart == -1) {
                continue;
            }

            logger.onLog(String.format("--- Grup TPK #%d (%d tekstur, data @ 0x%X) ---",
                    bIdx + 1, block.textures.size(), block.pixelDataStart));

            for (TexInfo tex : block.textures) {
                int absOffset = block.pixelDataStart + tex.dataOffset;
                if (absOffset < 0 || absOffset + tex.dataSize > out.length || tex.width == 0 || tex.height == 0) {
                    logger.onLog("[SKIP] " + tex.name + " (offset/dimensi luar batas)");
                    continue;
                }

                swizzleTextureWithMipmaps(out, absOffset, tex.width, tex.height, Math.max(1, tex.mipmaps), tex.format);
                totalConverted++;
            }
        }

        logger.onLog("[DONE] Total " + totalConverted + " tekstur berhasil di-swizzle ke NV2A Xbox!");
        return out;
    }

    private static void scanChunksRecursive(byte[] data, ByteBuffer buf, int start, int end,
                                            List<TpkBlock> blocks, LogCallback logger) {
        int pos = start;
        TpkBlock activeBlock = null;

        while (pos + 8 <= end) {
            int chunkId = buf.getInt(pos);
            int chunkSize = buf.getInt(pos + 4);

            // Lewati null padding / alignment bytes (0x00000000 atau 0x11111111)
            if (chunkId == 0x00000000 || chunkId == 0x11111111) {
                pos += 4;
                continue;
            }

            if (chunkSize < 0 || pos + 8 + chunkSize > end) {
                pos += 4;
                continue;
            }

            int payloadStart = pos + 8;
            int payloadEnd = payloadStart + chunkSize;

            // Di engine EA NFS, bit tertinggi (0x80000000) menandakan Container Chunk
            boolean isContainer = (chunkId & 0x80000000) != 0;

            if (chunkId == 0xB3300000 || chunkId == 0x80030000) {
                // Kontainer TPK baru dimulai
                TpkBlock newBlock = new TpkBlock();
                blocks.add(newBlock);
                scanTpkSubChunks(data, buf, payloadStart, payloadEnd, newBlock, logger);
            } else if (isContainer) {
                // Kontainer umum lainnya: selami isinya secara rekursif
                scanChunksRecursive(data, buf, payloadStart, payloadEnd, blocks, logger);
            } else if (chunkId == 0x33100002 || chunkId == 0x33200002) {
                // Jika ketemu sub-chunk TPK langsung tanpa wrapper B3300000
                if (activeBlock == null) {
                    activeBlock = new TpkBlock();
                    blocks.add(activeBlock);
                }
                parseTpkLeafChunk(data, buf, chunkId, payloadStart, payloadEnd, activeBlock, logger);
                if (activeBlock.pixelDataStart != -1 && !activeBlock.textures.isEmpty()) {
                    activeBlock = null; // Reset untuk grup TPK berikutnya
                }
            }

            pos = payloadEnd;
        }
    }

    private static void scanTpkSubChunks(byte[] data, ByteBuffer buf, int start, int end,
                                         TpkBlock block, LogCallback logger) {
        int pos = start;
        while (pos + 8 <= end) {
            int chunkId = buf.getInt(pos);
            int chunkSize = buf.getInt(pos + 4);

            if (chunkId == 0x00000000 || chunkId == 0x11111111) {
                pos += 4;
                continue;
            }

            if (chunkSize < 0 || pos + 8 + chunkSize > end) {
                pos += 4;
                continue;
            }

            int payloadStart = pos + 8;
            int payloadEnd = payloadStart + chunkSize;

            if ((chunkId & 0x80000000) != 0) {
                scanTpkSubChunks(data, buf, payloadStart, payloadEnd, block, logger);
            } else {
                parseTpkLeafChunk(data, buf, chunkId, payloadStart, payloadEnd, block, logger);
            }

            pos = payloadEnd;
        }
    }

    private static void parseTpkLeafChunk(byte[] data, ByteBuffer buf, int chunkId,
                                          int payloadStart, int payloadEnd, TpkBlock block, LogCallback logger) {
        int chunkSize = payloadEnd - payloadStart;

        // 0x33100002 = Array Texture Info (124 bytes per entri di NFSU2)
        if (chunkId == 0x33100002) {
            int entrySize = 124;
            int count = chunkSize / entrySize;
            for (int i = 0; i < count; i++) {
                int entryOff = payloadStart + (i * entrySize);
                if (entryOff + entrySize > payloadEnd) break;

                TexInfo info = new TexInfo();
                info.headerOffset = entryOff;

                byte[] nameBytes = new byte[24];
                System.arraycopy(data, entryOff + 96, nameBytes, 0, 24);
                info.name = new String(nameBytes).trim().replaceAll("[^a-zA-Z0-9_\\-]", "");

                info.dataOffset = buf.getInt(entryOff + 32);
                info.dataSize = buf.getInt(entryOff + 40);
                info.width = Short.toUnsignedInt(buf.getShort(entryOff + 48));
                info.height = Short.toUnsignedInt(buf.getShort(entryOff + 50));
                info.mipmaps = Byte.toUnsignedInt(data[entryOff + 54]);
                info.format = buf.getInt(entryOff + 60);

                // Set flag swizzle Xbox
                data[entryOff + 56] = (byte) (data[entryOff + 56] | 0x01);
                block.textures.add(info);
            }
        }
        // 0x33200002 = Raw Pixel Data Payload
        else if (chunkId == 0x33200002) {
            // Cari awal data pixel setelah padding alignment (0x11111111 / 0x00000000)
            int dataStart = payloadStart;
            while (dataStart + 4 <= payloadEnd) {
                int marker = buf.getInt(dataStart);
                if (marker == 0x11111111 || marker == 0x00000000) {
                    dataStart += 4;
                } else {
                    break;
                }
            }
            block.pixelDataStart = dataStart;
            block.pixelDataEnd = payloadEnd;
        }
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
            if (format == 0x31545844) { // DXT1
                swizzledMip = swizzleBlockCompressed(linearMip, Math.max(1, w / 4), Math.max(1, h / 4), 8);
            } else if (format == 0x33545844 || format == 0x35545844) { // DXT3 / DXT5
                swizzledMip = swizzleBlockCompressed(linearMip, Math.max(1, w / 4), Math.max(1, h / 4), 16);
            } else if (format == 0x12 || format == 0x00000012) { // P8
                swizzledMip = swizzleLinearPixels(linearMip, w, h, 1);
            } else { // ARGB8888 (0x15)
                swizzledMip = swizzleLinearPixels(linearMip, w, h, 4);
            }

            System.arraycopy(swizzledMip, 0, data, curOffset, mipBytes);
            curOffset += mipBytes;

            w = Math.max(1, w / 2);
            h = Math.max(1, h / 2);
        }
    }

    private static int calcMipSize(int w, int h, int format) {
        if (format == 0x31545844) {
            return Math.max(1, w / 4) * Math.max(1, h / 4) * 8;
        } else if (format == 0x33545844 || format == 0x35545844) {
            return Math.max(1, w / 4) * Math.max(1, h / 4) * 16;
        } else if (format == 0x12 || format == 0x00000012) {
            return w * h;
        }
        return w * h * 4;
    }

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
