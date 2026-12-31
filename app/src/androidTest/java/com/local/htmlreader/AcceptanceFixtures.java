package com.local.htmlreader;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Runs as the test APK's own process, without the target application's Kotlin runtime. */
public final class AcceptanceFixtures extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null) return null;
        if (name.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    @Override public synchronized ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (!"r".equals(mode) || name == null || uri.getPathSegments().size() != 1 ||
            !name.matches("sample\\.(html|xhtml|md|txt|pdf|epub|docx|xlsx|pptx)|scan\\.pdf|large\\.pdf|scroll\\.html|long\\.txt")) {
            throw new FileNotFoundException();
        }
        File file = new File(getContext().getCacheDir(), name);
        if (!file.isFile()) {
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (name.equals("long.txt") || name.equals("scroll.html")) {
                    try (Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
                        if (name.equals("long.txt")) {
                            writer.write("Start of the long reading sample\n");
                            for (int i=1; i<=60000; i++) writer.write("长文第 "+i+" 行。Long reader line for page testing.\n");
                        } else {
                            writer.write("<meta name=viewport content='width=device-width'><title>Scroll sample</title>");
                            for (int i=1; i<=160; i++) writer.write("<p>Scroll fixture paragraph "+i+"</p>\n");
                        }
                    }
                } else {
                    try (InputStream in = getContext().getAssets().open("acceptance/" + name)) {
                        byte[] buffer = new byte[65536];
                        for (int n; (n = in.read(buffer)) >= 0;) out.write(buffer, 0, n);
                    }
                }
            } catch (IOException e) {
                file.delete();
                throw new FileNotFoundException(e.getMessage());
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        if (columns == null) columns = new String[] {OpenableColumns.DISPLAY_NAME};
        MatrixCursor result = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String col : columns) row.add(OpenableColumns.DISPLAY_NAME.equals(col) ? uri.getLastPathSegment() : null);
        return result;
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
}
