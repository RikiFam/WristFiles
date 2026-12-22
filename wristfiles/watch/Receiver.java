package local.wristfiles;

import android.bluetooth.*;
import android.content.*;
import android.media.MediaScannerConnection;
import android.net.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import static local.wristfiles.Protocol.*;

public final class Receiver extends Session {
    static volatile Receiver instance;
    static volatile int revision;
    static volatile String recent;
    volatile String ip="",status="Ожидание телефона";
    volatile long last=SystemClock.elapsedRealtime();
    volatile boolean stopped,btReady;
    volatile BluetoothServerSocket radio;
    volatile SSLServerSocket server;
    Link link;
    Storage storage;
    final Set<Closeable> open=ConcurrentHashMap.newKeySet();
    final ExecutorService pool=Executors.newCachedThreadPool();
    final Object edits=new Object();
    final ConnectivityManager.NetworkCallback callback=new ConnectivityManager.NetworkCallback(){};
    @Override public void onCreate(){
        super.onCreate();
        foreground(Watch.class,"Приём файлов включён");
        try{
            storage=new Storage(Environment.getExternalStorageDirectory());
            link=new Link(this);
            instance=this;
            pool.execute(this::bluetooth);
            pool.execute(this::network);
            try{
                link.cm.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),callback);
            }catch(RuntimeException e){Log.w("WristFiles","WiFi request",e);}
        }catch(Exception e){Log.e("WristFiles","Start",e);stopSelf();}
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){last=SystemClock.elapsedRealtime();return START_NOT_STICKY;}
    @Override public void onDestroy(){
        instance=null;stopped=true;
        close(radio);close(server);for(Closeable s:open)close(s);
        if(link!=null)try{link.cm.unregisterNetworkCallback(callback);}catch(RuntimeException ignored){}
        pool.shutdownNow();super.onDestroy();
    }
    void bluetooth(){
        while(!stopped){
            try(BluetoothServerSocket listener=link.bluetooth().listenUsingRfcommWithServiceRecord("WristFiles",link.channel)){
                radio=listener;btReady=true;
                while(!stopped){
                    BluetoothSocket s=listener.accept();
                    if(!link.peer().equalsIgnoreCase(s.getRemoteDevice().getAddress())
                        ||s.getRemoteDevice().getBondState()!=BluetoothDevice.BOND_BONDED){close(s);continue;}
                    accept(s);
                }
            }catch(Exception e){if(!stopped)Log.w("WristFiles","BT listen",e);}
            btReady=false;
            if(!stopped)SystemClock.sleep(3000);
        }
    }
    void network(){
        while(!stopped){
            try{
                if(SystemClock.elapsedRealtime()-last>600000){stopSelf();return;}
                Network net=link.wifi();
                LinkProperties props=net==null?null:link.cm.getLinkProperties(net);
                InetAddress local=Link.address(props);
                String cert=link.certificate();
                if(local==null||cert.isEmpty()){SystemClock.sleep(1200);continue;}
                try(SSLServerSocket listener=(SSLServerSocket)link.tls(cert).getServerSocketFactory().createServerSocket();
                    DatagramSocket beacon=new DatagramSocket(null)){
                    server=listener;
                    listener.setReuseAddress(true);listener.setNeedClientAuth(true);
                    listener.bind(new InetSocketAddress(local,PORT));
                    listener.setSoTimeout(900);
                    net.bindSocket(beacon);
                    beacon.setBroadcast(true);
                    ip=local.getHostAddress();
                    InetAddress broadcast=Link.broadcast(local);
                    Set<InetAddress> targets=new HashSet<>();targets.add(broadcast);
                    for(RouteInfo route:props.getRoutes())if(route.isDefaultRoute()&&route.getGateway() instanceof Inet4Address)
                        targets.add(route.getGateway()); // The phone is the gateway when tethering.
                    byte[] data=PING.getBytes(StandardCharsets.US_ASCII);
                    while(!stopped&&cert.equals(link.certificate())&&local.equals(Link.address(link.cm.getLinkProperties(net)))){
                        if(SystemClock.elapsedRealtime()-last>600000){stopSelf();return;}
                        for(InetAddress dest:targets)try{
                            beacon.send(new DatagramPacket(data,data.length,dest,BEACON));
                        }catch(IOException ignored){}
                        try{accept(listener.accept());}catch(SocketTimeoutException ignored){}
                    }
                }
            }catch(Exception e){if(!stopped)Log.w("WristFiles","WiFi listen",e);}
            ip="";
            if(!stopped)SystemClock.sleep(1500);
        }
    }
    void accept(Closeable socket){
        if(stopped||open.size()>=4){close(socket);return;}
        open.add(socket);
        pool.execute(()->{
            try{
                if(socket instanceof SSLSocket){
                    SSLSocket s=(SSLSocket)socket;
                    s.setSoTimeout(6000);s.startHandshake();s.setSoTimeout(30000);
                    serve(new Link.Pipe(s,s.getInputStream(),s.getOutputStream()),"Wi-Fi");
                }else{
                    BluetoothSocket s=(BluetoothSocket)socket;
                    try(Link.Pipe pipe=new Link.Pipe(s,s.getInputStream(),s.getOutputStream())){
                        link.exchange(pipe,s.getRemoteDevice().getAddress());
                        serve(pipe,"Bluetooth");
                    }
                }
            }catch(Exception e){if(!stopped)Log.w("WristFiles","Connection",e);}
            finally{open.remove(socket);close(socket);}
        });
    }
    void serve(Link.Pipe pipe,String via)throws IOException{
        try(Link.Pipe p=pipe){
            if(p.in.readInt()!=MAGIC)return;
            int action=p.in.readUnsignedByte();
            String path=p.in.readUTF();
            last=SystemClock.elapsedRealtime();
            status="Связь · "+via;
            try{
                synchronized(edits){
                    if(action==LIST){
                        List<Entry> files=storage.list(path);
                        p.out.writeUTF("");p.out.writeUTF(ip);
                        p.out.writeLong(storage.directory(path).getUsableSpace());p.out.writeInt(files.size());
                        for(Entry e:files)e.write(p.out);
                        p.out.flush();return;
                    }
                    File file;
                    if(action==PUT){
                        String name=p.in.readUTF();long size=p.in.readLong();
                        file=storage.receive(path,name,size,p.in,p.out,n->{
                            p.tick();last=SystemClock.elapsedRealtime();
                            status=via+" · "+Protocol.size(n);
                        });
                    }else if(action==MKDIR)file=storage.mkdir(path,p.in.readUTF());
                    else if(action==DELETE)file=storage.remove(path,new Entry(p.in));
                    else throw new IOException("Неизвестная команда");
                    recent=action==PUT?path:null;
                    if(action==PUT){
                        getSharedPreferences("files",0).edit().putString("dir",path).apply();
                    }
                    revision++;
                    status=action==PUT?"Принято · "+via:action==DELETE?"Удалено":"Папка создана";
                    p.out.writeUTF("");p.out.writeUTF(file.getName());p.out.flush();
                    if(action!=MKDIR)MediaScannerConnection.scanFile(this,new String[]{file.getPath()},null,null);
                }
            }catch(Exception e){
                status="Ошибка передачи";
                p.out.writeUTF(e instanceof IOException && e.getMessage()!=null && e.getMessage().matches("(?s).*[А-Яа-яЁё].*")
                    ?e.getMessage():"Не удалось завершить операцию на часах");
                p.out.flush();
            }
        }
    }
}
