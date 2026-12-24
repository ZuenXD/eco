package app.eco;

import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** A folder like the ones the system picker gives, backed by this package's cache. */
public class Documents extends DocumentsProvider {
    static final String AUTHORITY = "fixtures.documents";
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_FLAGS, Document.COLUMN_LAST_MODIFIED};

    /** Same permission that Android gives when a person picks a folder. */
    static void allow(android.content.Context c) {
        empty(new File(c.getCacheDir(), "documents"));
        c.grantUriPermission("app.eco.sonidos", DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root"),
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
    }
    private static void empty(File folder) {
        File[] all = folder.listFiles();
        if (all != null) for (File f : all) { empty(f); f.delete(); }
    }
    @Override public boolean onCreate() { root().mkdirs(); return true; }
    private File root() { return new File(getContext().getCacheDir(), "documents"); }
    private File file(String id) { return id.equals("root") ? root() : new File(root(), id.substring(5)); }
    private String id(File f) { return f.equals(root()) ? "root" : "root/" + root().toURI().relativize(new File(f.getPath()).toURI()).getPath().replaceAll("/$", ""); }
    private void row(MatrixCursor c, File f) {
        c.addRow(new Object[]{id(f), f.getName(), f.isDirectory() ? Document.MIME_TYPE_DIR : "application/octet-stream", f.length(),
            Document.FLAG_SUPPORTS_WRITE | Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME | Document.FLAG_DIR_SUPPORTS_CREATE, 0});
    }
    @Override public Cursor queryRoots(String[] p) { return new MatrixCursor(new String[0]); }
    @Override public Cursor queryDocument(String id, String[] p) { MatrixCursor c = new MatrixCursor(COLUMNS); row(c, file(id)); return c; }
    @Override public Cursor queryChildDocuments(String id, String[] p, String sort) {
        MatrixCursor c = new MatrixCursor(COLUMNS); File[] l = file(id).listFiles(); if (l != null) for (File f : l) row(c, f); return c;
    }
    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal s) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode));
    }
    @Override public boolean isChildDocument(String parent, String child) { return child.startsWith(parent); }
    @Override public String createDocument(String parent, String mime, String name) throws FileNotFoundException {
        File f = new File(file(parent), name);
        for (int i = 1; f.exists(); i++) f = new File(file(parent), name + " (" + i + ")");
        try { if (mime.equals(Document.MIME_TYPE_DIR) ? !f.mkdir() : !f.createNewFile()) throw new FileNotFoundException(); }
        catch (IOException e) { throw new FileNotFoundException(e.getMessage()); }
        return id(f);
    }
    @Override public void deleteDocument(String id) { file(id).delete(); }
    @Override public String renameDocument(String id, String name) { File to = new File(file(id).getParentFile(), name); file(id).renameTo(to); return id(to); }
}
