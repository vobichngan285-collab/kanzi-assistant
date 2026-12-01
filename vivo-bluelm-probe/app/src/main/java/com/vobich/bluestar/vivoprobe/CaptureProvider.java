package com.vobich.bluestar.vivoprobe;
import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public final class CaptureProvider extends ContentProvider {
    static final Uri URI=Uri.parse("content://com.vobich.bluestar.vivovisionprobe.capture/photo.jpg");
    static File file(Context c){return new File(c.getCacheDir(),"vivo-probe-camera.jpg");}
    @Override public boolean onCreate(){return true;}
    private File checked(Uri uri){if(!URI.equals(uri))throw new IllegalArgumentException("Unknown capture URI");return file(getContext());}
    @Override public String getType(Uri uri){checked(uri);return "image/jpeg";}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        File f=checked(uri);if(!f.isFile())throw new FileNotFoundException("No active capture");
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.parseMode(mode));
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){
        File f=checked(uri);String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(cols);Object[] row=new Object[cols.length];
        for(int i=0;i<cols.length;i++){if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))row[i]="photo.jpg";else if(OpenableColumns.SIZE.equals(cols[i]))row[i]=f.length();}
        cursor.addRow(row);return cursor;
    }
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
