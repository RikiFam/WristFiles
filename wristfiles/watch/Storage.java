package local.wristfiles;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static local.wristfiles.Protocol.*;

final class Storage {
    private final File root;
    static final String TEMP=".wf-incoming-";
    Storage(File root)throws IOException{this.root=root.getCanonicalFile();}
    static String check(String name)throws IOException{
        if(name.isEmpty()||name.equals(".")||name.equals("..")||name.startsWith(TEMP)
            ||name.matches("(?s).*[\\p{Cntrl}/\\\\:*?\"<>|].*")||name.endsWith(".")||name.endsWith(" ")
            ||name.getBytes(StandardCharsets.UTF_8).length>255)
            throw new IOException("Недопустимое имя файла или папки");
        return name;
    }
    File resolve(String path)throws IOException{
        File file=root;
        if(!path.isEmpty())for(String part:path.split("/",-1)){
            if(file.equals(root)&&"Android".equalsIgnoreCase(part))throw new IOException("Системная папка недоступна");
            file=new File(file,check(part));
            if(!file.getCanonicalFile().equals(file)||Files.isSymbolicLink(file.toPath()))
                throw new IOException("Ссылки недоступны");
        }
        return file;
    }
    File directory(String path)throws IOException{
        File f=resolve(path);
        if(!f.isDirectory())throw new IOException("Папка не найдена. Вернитесь на уровень выше");
        return f;
    }
    List<Entry> list(String path)throws IOException{
        File dir=directory(path);
        File[] files=dir.listFiles();
        if(files==null)throw new IOException("Нет доступа к папке");
        ArrayList<Entry> result=new ArrayList<>();
        for(File f:files){
            String name=f.getName();
            if(name.startsWith(TEMP)||dir.equals(root)&&"Android".equalsIgnoreCase(name)
                    ||Files.isSymbolicLink(f.toPath()))continue;
            result.add(new Entry(f));
        }
        if(result.size()>MAX_ITEMS)throw new IOException("Слишком много файлов в папке");
        result.sort(Comparator.comparing((Entry e)->!e.dir).thenComparing(e->e.name,String.CASE_INSENSITIVE_ORDER));
        return result;
    }
    File mkdir(String dir,String name)throws IOException{
        directory(dir);
        File f=resolve(join(dir,check(name)));
        if(!f.mkdir())throw new IOException(f.exists()?"Это имя уже занято":"Не удалось создать папку");
        return f;
    }
    File remove(String dir,Entry e)throws IOException{
        File f=resolve(join(dir,check(e.name)));
        if(e.dir||!f.isFile()||f.length()!=e.size||f.lastModified()!=e.modified)
            throw new IOException("Файл изменён или отсутствует. Обновите список");
        if(!f.delete())throw new IOException("Не удалось удалить файл");
        return f;
    }
    interface Tick { void update(long bytes); }
    File receive(String path,String name,long expected,DataInputStream in,DataOutputStream out,Tick tick)throws Exception{
        File dir=directory(path);
        resolve(join(path,check(name)));
        if(expected< -1 || expected>dir.getUsableSpace()-1048576)throw new IOException("Недостаточно места на часах");
        File temp=File.createTempFile(TEMP,".part",dir);
        try{
            done(out);
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            byte[] buf=new byte[BLOCK];
            long total=0;
            try(FileOutputStream file=new FileOutputStream(temp)){
                while(true){
                    int len=in.readInt();
                    if(len==0)break;
                    if(len<0||len>BLOCK||expected>=0&&total+len>expected)throw new IOException("Неверный размер файла");
                    in.readFully(buf,0,len);
                    hash.update(buf,0,len);
                    file.write(buf,0,len);
                    total+=len;tick.update(total);
                }
                file.getFD().sync();
            }
            byte[] other=new byte[32];in.readFully(other);
            if(expected>=0&&expected!=total||!MessageDigest.isEqual(hash.digest(),other))
                throw new IOException("Файл передан не полностью");
            int dot=name.lastIndexOf('.');
            String base=dot>0?name.substring(0,dot):name,ext=dot>0?name.substring(dot):"";
            for(int i=0;i<10000;i++){
                String candidate=i==0?name:base+" ("+i+")"+ext;
                File dest=resolve(join(path,check(candidate)));
                if(dest.exists())continue;
                try{
                    Files.move(temp.toPath(),dest.toPath());
                    return dest;
                }catch(FileAlreadyExistsException ignored){}
            }
            throw new IOException("Не удалось подобрать свободное имя");
        }finally{if(temp.exists())temp.delete();}
    }
}
