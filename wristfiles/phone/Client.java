package local.wristfiles;

import android.bluetooth.*;
import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import static local.wristfiles.Protocol.*;

final class Client {
    static final int AUTO=0,WIFI=1,BT=2;
    final Link link;
    String address="",via="";
    int mode;
    volatile Closeable current;
    volatile boolean cancelled;
    Client(Context c){link=new Link(c);}
    void cancel(){cancelled=true;close(current);}
    void check()throws IOException{if(cancelled)throw new IOException("Операция отменена");}
    private InetAddress discover()throws Exception{
        long until=SystemClock.elapsedRealtime()+1850;
        try(DatagramSocket udp=new DatagramSocket(null)){
            current=udp;check();
            udp.setReuseAddress(true);udp.bind(new InetSocketAddress(BEACON));
            byte[] buf=new byte[80];
            while(true){
                long left=until-SystemClock.elapsedRealtime();
                if(left<=0)throw new SocketTimeoutException();
                udp.setSoTimeout((int)left);
                DatagramPacket p=new DatagramPacket(buf,buf.length);udp.receive(p);
                if(p.getAddress() instanceof Inet4Address && p.getAddress().isSiteLocalAddress()
                    &&PING.equals(new String(buf,0,p.getLength(),StandardCharsets.US_ASCII)))return p.getAddress();
            }
        }
    }
    private Link.Pipe wifi(InetAddress peer)throws Exception{
        if(!peer.isSiteLocalAddress())throw new IOException("Укажите локальный адрес");
        SSLSocket socket=(SSLSocket)link.tls(link.certificate()).getSocketFactory().createSocket();
        current=socket;
        try{
            check();
            // Let Android route LAN and tethered traffic, including any active VPN policy.
            socket.connect(new InetSocketAddress(peer,PORT),1800);
            socket.setSoTimeout(5000);socket.startHandshake();socket.setSoTimeout(35000);
            address=peer.getHostAddress();via="Wi-Fi";
            return new Link.Pipe(socket,socket.getInputStream(),socket.getOutputStream());
        }catch(Exception e){close(socket);throw e;}
    }
    private Link.Pipe connect()throws Exception{
        check();
        if(link.peer().isEmpty())throw new IOException("Выберите часы в меню связи");
        if(mode!=BT&&!link.certificate().isEmpty()){
            if(!address.isEmpty())try{
                return wifi(InetAddresses.parseNumericAddress(address));
            }catch(Exception e){Log.w("WristFiles","Saved IP unavailable",e);address="";}
            check();
            try{return wifi(discover());}catch(Exception e){
                Log.w("WristFiles","Discovery",e);
                if(mode==WIFI)throw new IOException("Нет связи по Wi-Fi. Откройте приложение на часах или укажите их IP");
            }
        }
        if(mode==WIFI)throw new IOException("Сначала выберите «Авто» и подключитесь по Bluetooth");
        check();
        try{
            String address=link.peer();
            BluetoothDevice watch=link.bluetooth().getRemoteDevice(address);
            if(watch.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("Нет сопряжения");
            BluetoothSocket s=watch.createRfcommSocketToServiceRecord(link.channel);
            current=s;
            ScheduledFuture<?> deadline=Link.Pipe.timer.schedule(()->close(s),13,TimeUnit.SECONDS);
            try{
                check();s.connect();via="Bluetooth";
                Link.Pipe pipe=new Link.Pipe(s,s.getInputStream(),s.getOutputStream());
                try{link.exchange(pipe,address);return pipe;}
                catch(Exception e){pipe.close();throw e;}
            }catch(Exception e){close(s);throw e;}
            finally{deadline.cancel(false);}
        }catch(SecurityException e){throw new IOException("Разрешите доступ к устройствам поблизости");}
        catch(IOException e){throw new IOException("Откройте «Файлы часов» на часах и нажмите «Обновить»");}
    }
    private Link.Pipe request(int action,String path)throws Exception{
        Link.Pipe p=connect();
        try{check();p.out.writeInt(MAGIC);p.out.writeByte(action);p.out.writeUTF(path);return p;}
        catch(Exception e){p.close();throw e;}
    }
    static final class Listing {
        final long space;
        final ArrayList<Entry> entries=new ArrayList<>();
        Listing(Link.Pipe pipe)throws IOException{
            space=pipe.in.readLong();
            int count=pipe.in.readInt();
            if(count<0||count>MAX_ITEMS)throw new IOException("Неверный список");
            for(int i=0;i<count;i++){entries.add(new Entry(pipe.in));pipe.tick();}
        }
    }
    Listing list(String path)throws Exception{
        try(Link.Pipe p=request(LIST,path)){
            p.out.flush();status(p.in);
            String hint=p.in.readUTF();
            if(via.equals("Bluetooth")&&!hint.isEmpty())address=hint;
            return new Listing(p);
        }
    }
    void mkdir(String dir,String name)throws Exception{
        try(Link.Pipe p=request(MKDIR,dir)){
            p.out.writeUTF(name);p.out.flush();status(p.in);p.in.readUTF();
        }
    }
    void delete(String dir,Entry e)throws Exception{
        try(Link.Pipe p=request(DELETE,dir)){
            e.write(p.out);p.out.flush();status(p.in);p.in.readUTF();
        }
    }
    interface Tick { void update(long bytes); }
    String put(String dir,String name,long length,InputStream input,Tick tick)throws Exception{
        try(Link.Pipe p=request(PUT,dir)){
            p.out.writeUTF(name);p.out.writeLong(length);p.out.flush();status(p.in);
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            byte[] buf=new byte[BLOCK];
            long total=0;
            for(int n;(n=input.read(buf))!=-1;){
                check();
                if(n==0)continue;
                p.out.writeInt(n);p.out.write(buf,0,n);hash.update(buf,0,n);p.tick();
                total+=n;tick.update(total);
            }
            check();p.out.writeInt(0);p.out.write(hash.digest());p.out.flush();
            status(p.in);return p.in.readUTF();
        }
    }
}
