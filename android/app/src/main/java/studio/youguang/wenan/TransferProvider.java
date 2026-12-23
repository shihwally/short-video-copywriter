package studio.youguang.wenan;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** A grant covers one random camera target, or a read-only copy of this APK. */
public final class TransferProvider extends ContentProvider {
    static final String AUTHORITY="studio.youguang.wenan.transfer";
    static Uri uri(String name){return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build();}
    static final String APP="ShortVideo-Wenan.apk";
    static File cameraFolder(Context c){File folder=new File(c.getCacheDir(),"photo");folder.mkdirs();return folder;}
    private File resolve(Uri uri){
        if(!AUTHORITY.equals(uri.getAuthority())||uri.getPathSegments().size()!=1)throw new IllegalArgumentException();
        String name=uri.getLastPathSegment();
        if(APP.equals(name))return new File(getContext().getApplicationInfo().sourceDir);
        if(name!=null&&name.matches("[0-9a-f]{32}\\.jpg"))return new File(cameraFolder(getContext()),name);
        throw new IllegalArgumentException();
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){resolve(uri);return APP.equals(uri.getLastPathSegment())?"application/vnd.android.package-archive":"image/jpeg";}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        File file=resolve(uri);
        if(APP.equals(uri.getLastPathSegment())&&!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.parseMode(mode));
    }
    @Override public Cursor query(Uri uri,String[] projection,String where,String[] args,String order){
        File file=resolve(uri);
        String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(columns,1);
        Object[] row=new Object[columns.length];
        for(int i=0;i<columns.length;++i){
            if(OpenableColumns.DISPLAY_NAME.equals(columns[i]))row[i]=uri.getLastPathSegment();
            if(OpenableColumns.SIZE.equals(columns[i]))row[i]=file.length();
        }
        cursor.addRow(row);return cursor;
    }
    @Override public Uri insert(Uri uri,ContentValues data){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String s,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues data,String s,String[] args){throw new UnsupportedOperationException();}
}
