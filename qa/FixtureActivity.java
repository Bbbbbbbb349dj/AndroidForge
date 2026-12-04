package com.nuvio.fusion.fixture;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.FileNotFoundException;

public final class FixtureActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = Uri.parse("content://com.nuvio.fusion.fixture.video/fixture.mp4");
        try (InputStream input = getAssets().open("fixture.mp4");
             FileOutputStream output = openFileOutput("fixture.mp4", MODE_PRIVATE)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to stage local test video", failure);
        }
        startActivity(new Intent(Intent.ACTION_VIEW)
            .setClassName("com.nuvio.enhanced", "com.nuvio.app.LocalVideoPlayerActivity")
            .setDataAndType(uri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        finish();
    }

    public static final class VideoProvider extends ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return "video/mp4"; }
        @Override public Cursor query(Uri uri, String[] projection, String selection,
                                      String[] args, String sortOrder) {
            File file = fixture();
            MatrixCursor cursor = new MatrixCursor(new String[] {
                OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE
            });
            cursor.addRow(new Object[] { file.getName(), file.length() });
            return cursor;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            if (!"r".equals(mode) || !"/fixture.mp4".equals(uri.getPath())) {
                throw new FileNotFoundException(uri.toString());
            }
            return ParcelFileDescriptor.open(fixture(), ParcelFileDescriptor.MODE_READ_ONLY);
        }
        private File fixture() { return new File(getContext().getFilesDir(), "fixture.mp4"); }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
            throw new UnsupportedOperationException();
        }
        @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    }
}
