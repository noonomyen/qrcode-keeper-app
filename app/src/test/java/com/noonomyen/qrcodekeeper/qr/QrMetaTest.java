package com.noonomyen.qrcodekeeper.qr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.junit.Test;

public class QrMetaTest {

    @Test
    public void reportsVersionMatrixAndCodewordLayout() {
        QrData data = new QrData(5, ErrorCorrectionLevel.H.getBits(), 2, new byte[0], "HELLO");
        QrMeta.Info info = QrMeta.inspect(data);

        assertEquals(5, info.version);
        assertEquals(37, info.dimension);
        assertEquals("H", info.ecLabel);
        assertEquals(2, info.mask);
        assertEquals(134, info.totalCodewords);
        assertEquals(info.totalCodewords, info.dataCodewords + info.ecCodewords);
        assertTrue(info.blocks > 0);
    }
}
