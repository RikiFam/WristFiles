package local.wristfiles;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.*;

public final class OpenFile extends ContentProvider {
    static Uri uri(String path){return new Uri.Builder().scheme("content").authority("io.github.wristfiles.transfer.open").appendEncodedPath(Uri.encode(path,"/")).build();}
    private File file(Uri uri)throws FileNotFoundException{
        try{
            String path=uri.getPath();
            if(path!=null&&path.startsWith("/")){
                File f=new Storage(Environment.getExternalStorageDirectory()).resolve(path.substring(1));
                if(f.isFile())return f;
            }
        }catch(IOException ignored){}
        throw new FileNotFoundException();
    }
    public boolean onCreate(){return true;}
    public String getType(Uri uri){
        String name=uri.getLastPathSegment();
        String ext=name==null?"":name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return type==null?"application/octet-stream":type;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri uri,String[] columns,String selection,String[] args,String sort){
        if(columns==null)columns=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor cursor=new MatrixCursor(columns);
        try{
            File f=file(uri);
            MatrixCursor.RowBuilder row=cursor.newRow();
            for(String col:columns){
                if(OpenableColumns.DISPLAY_NAME.equals(col))row.add(f.getName());
                else if(OpenableColumns.SIZE.equals(col))row.add(f.length());
                else if("mime_type".equals(col))row.add(getType(uri));
                else row.add(null);
            }
        }catch(IOException ignored){}
        return cursor;
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
