package com.noonomyen.qrcodekeeper.qr;

public final class QrData {
    public final int version;
    public final int ecLevelBits;
    public final int mask;
    public final byte[] codewords;
    public final String text;

    public QrData(int version, int ecLevelBits, int mask, byte[] codewords, String text) {
        this.version = version;
        this.ecLevelBits = ecLevelBits;
        this.mask = mask;
        this.codewords = codewords;
        this.text = text;
    }
}
