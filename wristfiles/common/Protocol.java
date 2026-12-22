package local.wristfiles;

import java.io.*;
import java.util.*;

final class Protocol {
    static final int MAGIC=0x57463102, PORT=28641, BEACON=28642;
    static final int LIST=1, MKDIR=2, PUT=3, DELETE=4;
    static final int BLOCK=65536, MAX_ITEMS=100000;
    static final String PING="wristfiles-2";

    static final class Entry {
        final String name;
        final boolean dir;
        final long size,modified;
        Entry(File f){this(f.getName(),f.isDirectory(),f.length(),f.lastModified());}
        Entry(String n,boolean d,long s,long m){name=n;dir=d;size=s;modified=m;}
        Entry(DataInputStream in)throws IOException{this(in.readUTF(),in.readBoolean(),in.readLong(),in.readLong());}
        void write(DataOutputStream out)throws IOException{
            out.writeUTF(name);out.writeBoolean(dir);out.writeLong(size);out.writeLong(modified);
        }
    }
    static String join(String parent,String name){return parent.isEmpty()?name:parent+"/"+name;}
    static String parent(String path){return path.substring(0,Math.max(0,path.lastIndexOf('/')));}
    static void status(DataInputStream in)throws IOException{
        String error=in.readUTF();
        if(!error.isEmpty())throw new IOException(error);
    }
    static void done(DataOutputStream out)throws IOException{out.writeUTF("");out.flush();}
    static String readable(Throwable t){
        String m=t.getMessage();
        if(m!=null && m.matches("(?s).*[А-Яа-яЁё].*"))return m;
        return "Связь прервалась. Обновите список и проверьте результат";
    }
    static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    static String size(long n) {
        if(n<0)return "—";
        if(n<1024)return n+" Б";
        double val=n;
        String unit="";
        for(String u:new String[]{"КБ","МБ","ГБ","ТБ"}){unit=u;val/=1024;if(val<1024)break;}
        return String.format(Locale.forLanguageTag("ru"),val>=100?"%.0f %s":"%.1f %s",val,unit);
    }
}
