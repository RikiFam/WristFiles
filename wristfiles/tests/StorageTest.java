package local.wristfiles;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static local.wristfiles.Protocol.*;

public class StorageTest {
    interface Task {void run()throws Exception;}
    static void reject(Task t)throws Exception{
        try{t.run();throw new AssertionError("Unexpected success");}catch(IOException ok){}
    }
    static File put(Storage disk,byte[] content,long expected,boolean corrupt)throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(bytes);
        for(int p=0;p<content.length;p+=BLOCK){
            int n=Math.min(BLOCK,content.length-p);
            d.writeInt(n);d.write(content,p,n);
        }
        d.writeInt(0);d.write(corrupt?new byte[32]:MessageDigest.getInstance("SHA-256").digest(content));
        return disk.receive("Книги","Книга — 1.epub",expected,
            new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())),
            new DataOutputStream(new ByteArrayOutputStream()),n->{});
    }
    public static void main(String[] args)throws Exception{
        File root=Files.createTempDirectory("wrist-files-test").toFile();
        Storage disk=new Storage(root);
        File dir=disk.mkdir("","Книги");
        for(String name:new String[]{"..","../a","/root","Android/data","android","Книги//test","C:\\dir","Книги/.."})
            reject(()->disk.resolve(name));
        reject(()->disk.mkdir("","x/y"));
        reject(()->disk.remove("",new Entry(dir)));
        byte[] content=new byte[BLOCK*3+45];
        new Random(11).nextBytes(content);
        File first=put(disk,content,-1,false);
        File second=put(disk,new byte[0],0,false);
        assert second.getName().endsWith("(1).epub");
        assert Arrays.equals(content,Files.readAllBytes(first.toPath()));
        reject(()->put(disk,content,-1,true));
        reject(()->put(disk,content,content.length+1,false));
        assert dir.list().length==2;
        Entry old=new Entry(first);
        Files.write(first.toPath(),new byte[]{42});
        reject(()->disk.remove("Книги",old));
        for(Entry item:disk.list("Книги"))disk.remove("Книги",item);
        assert dir.delete()&&root.delete();
        System.out.println("Storage tests OK");
    }
}
