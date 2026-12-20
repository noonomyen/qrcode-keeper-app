package com.noonomyen.qrcodekeeper.data;

import com.noonomyen.qrcodekeeper.qr.QrData;

public final class QrEntry {
    public final long id;
    public final String name;
    public final QrData qr;
    public final long createdAt;

    public QrEntry(long id, String name, QrData qr, long createdAt) {
        this.id = id;
        this.name = name;
        this.qr = qr;
        this.createdAt = createdAt;
    }
}
