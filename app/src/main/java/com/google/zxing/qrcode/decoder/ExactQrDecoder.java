package com.google.zxing.qrcode.decoder;

import com.google.zxing.ChecksumException;
import com.google.zxing.DecodeHintType;
import com.google.zxing.FormatException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.DecoderResult;
import com.google.zxing.common.reedsolomon.GenericGF;
import com.google.zxing.common.reedsolomon.ReedSolomonDecoder;
import com.google.zxing.common.reedsolomon.ReedSolomonEncoder;
import com.google.zxing.common.reedsolomon.ReedSolomonException;

import java.util.Map;

// Lives in ZXing's package to use its package-private parser without reflection.
public final class ExactQrDecoder {

    private ExactQrDecoder() {
    }

    public static final class Result {
        private final String text;
        private final int version;
        private final ErrorCorrectionLevel ecLevel;
        private final int maskPattern;
        private final byte[] codewords;

        Result(String text, int version, ErrorCorrectionLevel ecLevel, int maskPattern, byte[] codewords) {
            this.text = text;
            this.version = version;
            this.ecLevel = ecLevel;
            this.maskPattern = maskPattern;
            this.codewords = codewords;
        }

        public String getText() {
            return text;
        }

        public int getVersion() {
            return version;
        }

        public ErrorCorrectionLevel getEcLevel() {
            return ecLevel;
        }

        public int getMaskPattern() {
            return maskPattern;
        }

        public byte[] getCodewords() {
            return codewords;
        }
    }

    public static String decodeStoredText(int versionNumber, int ecLevelBits, byte[] codewords) {
        if (codewords == null) {
            return null;
        }
        try {
            Version version = Version.getVersionForNumber(versionNumber);
            ErrorCorrectionLevel ecLevel = ErrorCorrectionLevel.forBits(ecLevelBits);
            if (version == null || ecLevel == null) {
                return null;
            }
            DataBlock[] blocks = DataBlock.getDataBlocks(codewords, version, ecLevel);
            int totalDataBytes = 0;
            for (DataBlock block : blocks) {
                totalDataBytes += block.getNumDataCodewords();
            }
            byte[] dataBytes = new byte[totalDataBytes];
            int dataOffset = 0;
            for (DataBlock block : blocks) {
                System.arraycopy(block.getCodewords(), 0, dataBytes, dataOffset, block.getNumDataCodewords());
                dataOffset += block.getNumDataCodewords();
            }
            DecoderResult decoded = DecodedBitStreamParser.decode(
                    dataBytes, version, ecLevel, java.util.Collections.emptyMap());
            return decoded.getText();
        } catch (Exception e) {
            return null;
        }
    }

    public static Result decode(BitMatrix bits, Map<DecodeHintType, ?> hints)
            throws FormatException, ChecksumException {
        BitMatrixParser parser = new BitMatrixParser(bits);
        FormatException fe = null;
        ChecksumException ce = null;
        try {
            return decode(parser, hints);
        } catch (FormatException e) {
            fe = e;
        } catch (ChecksumException e) {
            ce = e;
        }

        try {
            parser.remask();
            parser.setMirror(true);
            parser.readVersion();
            parser.readFormatInformation();
            parser.mirror();
            return decode(parser, hints);
        } catch (FormatException | ChecksumException e) {
            if (fe != null) {
                throw fe;
            }
            throw ce;
        }
    }

    private static Result decode(BitMatrixParser parser, Map<DecodeHintType, ?> hints)
            throws FormatException, ChecksumException {
        Version version = parser.readVersion();
        FormatInformation formatInfo = parser.readFormatInformation();
        ErrorCorrectionLevel ecLevel = formatInfo.getErrorCorrectionLevel();
        int maskPattern = formatInfo.getDataMask();

        byte[] rawCodewords = parser.readCodewords();
        DataBlock[] blocks = DataBlock.getDataBlocks(rawCodewords, version, ecLevel);

        ReedSolomonDecoder rsDecoder = new ReedSolomonDecoder(GenericGF.QR_CODE_FIELD_256);
        ReedSolomonEncoder rsEncoder = new ReedSolomonEncoder(GenericGF.QR_CODE_FIELD_256);

        int totalDataBytes = 0;
        for (DataBlock block : blocks) {
            totalDataBytes += block.getNumDataCodewords();
        }
        byte[] dataBytes = new byte[totalDataBytes];
        int dataOffset = 0;

        for (DataBlock block : blocks) {
            byte[] blockCodewords = block.getCodewords();
            int numData = block.getNumDataCodewords();
            int numEc = blockCodewords.length - numData;

            int[] received = new int[blockCodewords.length];
            for (int i = 0; i < blockCodewords.length; i++) {
                received[i] = blockCodewords[i] & 0xFF;
            }
            try {
                rsDecoder.decodeWithECCount(received, numEc);
            } catch (ReedSolomonException e) {
                throw ChecksumException.getChecksumInstance();
            }

            int[] canonical = new int[blockCodewords.length];
            System.arraycopy(received, 0, canonical, 0, numData);
            rsEncoder.encode(canonical, numEc);
            for (int i = 0; i < blockCodewords.length; i++) {
                blockCodewords[i] = (byte) canonical[i];
            }

            System.arraycopy(blockCodewords, 0, dataBytes, dataOffset, numData);
            dataOffset += numData;
        }

        DecoderResult decoded = DecodedBitStreamParser.decode(dataBytes, version, ecLevel, hints);
        byte[] interleaved = interleave(blocks, version, ecLevel);
        return new Result(decoded.getText(), version.getVersionNumber(), ecLevel, maskPattern, interleaved);
    }

    private static byte[] interleave(DataBlock[] blocks, Version version, ErrorCorrectionLevel ecLevel) {
        int ecPerBlock = version.getECBlocksForLevel(ecLevel).getECCodewordsPerBlock();
        int blockCount = blocks.length;
        int shorterData = blocks[0].getNumDataCodewords();

        int longerStart = blockCount;
        while (longerStart > 0 && blocks[longerStart - 1].getNumDataCodewords() > shorterData) {
            longerStart--;
        }

        byte[] raw = new byte[version.getTotalCodewords()];
        int offset = 0;

        for (int i = 0; i < shorterData; i++) {
            for (int j = 0; j < blockCount; j++) {
                raw[offset++] = blocks[j].getCodewords()[i];
            }
        }
        for (int j = longerStart; j < blockCount; j++) {
            raw[offset++] = blocks[j].getCodewords()[shorterData];
        }
        for (int i = 0; i < ecPerBlock; i++) {
            for (int j = 0; j < blockCount; j++) {
                DataBlock block = blocks[j];
                raw[offset++] = block.getCodewords()[block.getNumDataCodewords() + i];
            }
        }
        if (offset != raw.length) {
            throw new IllegalStateException("Codeword interleave mismatch");
        }
        return raw;
    }
}
