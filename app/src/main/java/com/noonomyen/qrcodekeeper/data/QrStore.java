package com.noonomyen.qrcodekeeper.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.google.zxing.qrcode.decoder.ExactQrDecoder;
import com.noonomyen.qrcodekeeper.qr.QrData;

import java.util.ArrayList;
import java.util.List;

public final class QrStore {

    private static final String DB_NAME = "qrcode_keeper.db";
    private static final int DB_VERSION = 2;
    private static final String TABLE = "qr_codes";

    private static QrStore instance;

    private final Helper helper;

    private QrStore(Context context) {
        helper = new Helper(context.getApplicationContext());
    }

    public static synchronized QrStore get(Context context) {
        if (instance == null) {
            instance = new QrStore(context);
        }
        return instance;
    }

    private static final String[] COLUMNS =
            {"id", "name", "version", "ec_level", "mask", "codewords", "text", "created_at"};

    public List<QrEntry> all() {
        List<QrEntry> entries = new ArrayList<>();
        try (Cursor cursor = helper.getReadableDatabase().query(
                TABLE, COLUMNS, null, null, null, null, "created_at DESC, id DESC")) {
            while (cursor.moveToNext()) {
                entries.add(readEntry(cursor));
            }
        }
        return entries;
    }

    public QrEntry get(long id) {
        try (Cursor cursor = helper.getReadableDatabase().query(
                TABLE, COLUMNS, "id = ?", new String[]{Long.toString(id)}, null, null, null)) {
            if (!cursor.moveToFirst()) {
                return null;
            }
            return readEntry(cursor);
        }
    }

    private static QrEntry readEntry(Cursor cursor) {
        int version = cursor.getInt(2);
        int ecLevel = cursor.getInt(3);
        int mask = cursor.getInt(4);
        byte[] codewords = cursor.getBlob(5);
        String text = cursor.isNull(6) ? null : cursor.getString(6);
        if (text == null) {
            text = ExactQrDecoder.decodeStoredText(version, ecLevel, codewords);
        }
        QrData qr = new QrData(version, ecLevel, mask, codewords, text);
        return new QrEntry(cursor.getLong(0), cursor.getString(1), qr, cursor.getLong(7));
    }

    public QrEntry insert(String name, QrData qr) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("version", qr.version);
        values.put("ec_level", qr.ecLevelBits);
        values.put("mask", qr.mask);
        values.put("codewords", qr.codewords);
        values.put("text", qr.text);
        values.put("created_at", now);
        long id = helper.getWritableDatabase().insertOrThrow(TABLE, null, values);
        return new QrEntry(id, name, qr, now);
    }

    public boolean rename(long id, String name) {
        ContentValues values = new ContentValues();
        values.put("name", name);
        int updated = helper.getWritableDatabase().update(
                TABLE, values, "id = ?", new String[]{Long.toString(id)});
        return updated > 0;
    }

    public boolean delete(long id) {
        int deleted = helper.getWritableDatabase().delete(TABLE, "id = ?", new String[]{Long.toString(id)});
        return deleted > 0;
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
            setWriteAheadLoggingEnabled(true);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE " + TABLE + " ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "name TEXT NOT NULL, "
                    + "version INTEGER NOT NULL, "
                    + "ec_level INTEGER NOT NULL, "
                    + "mask INTEGER NOT NULL, "
                    + "codewords BLOB NOT NULL, "
                    + "text TEXT, "
                    + "created_at INTEGER NOT NULL)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN text TEXT");
            }
        }
    }
}
