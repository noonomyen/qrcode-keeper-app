package com.noonomyen.qrcodekeeper.qr;

public final class QrMatrix {
    public static final int QUIET_ZONE = 4;

    public final int version;
    public final int dimension;
    private final boolean[] modules;

    QrMatrix(int version, boolean[] modules) {
        this.version = version;
        this.dimension = 17 + 4 * version;
        this.modules = modules;
    }

    public boolean isDark(int x, int y) {
        return modules[y * dimension + x];
    }
}
