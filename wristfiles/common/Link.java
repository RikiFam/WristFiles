package local.wristfiles;

import android.bluetooth.*;
import android.content.*;
import android.net.*;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import static local.wristfiles.Protocol.*;

final class Link {
    final Context app;
    static final UUID channel=UUID.fromString("ddfac4b0-ff84-4c64-bc6d-7b35db8c4201");
    private static final String KEY="wristfiles-transport-v2";
    final SharedPreferences pairing;
    final ConnectivityManager cm;
    Link(Context context){
        app=context.getApplicationContext();
        pairing=app.getSharedPreferences("pairing",Context.MODE_PRIVATE);
        cm=app.getSystemService(ConnectivityManager.class);
    }
    String peer(){return pairing.getString("address","");}
    String certificate(){return pairing.getString("certificate","");}
    void choose(String address){
        if(!peer().equals(address))pairing.edit().putString("address",address).remove("certificate").apply();
    }
    BluetoothAdapter bluetooth()throws IOException{
        BluetoothAdapter a=app.getSystemService(BluetoothManager.class).getAdapter();
        if(a==null||!a.isEnabled())throw new IOException("Bluetooth выключен");
        return a;
    }
    private static synchronized KeyStore identity()throws Exception{
        KeyStore local=KeyStore.getInstance("AndroidKeyStore");
        local.load(null);
        if(!local.containsAlias(KEY)){
            KeyPairGenerator generator=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
            // Conscrypt hashes the handshake before asking Android Keystore to sign it.
            generator.initialize(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
                .build());
            generator.generateKeyPair();
        }
        // Remove the test build's superseded key so TLS presents the exchanged certificate.
        if(local.containsAlias("wristfiles-transport"))local.deleteEntry("wristfiles-transport");
        return local;
    }
    static X509Certificate parse(byte[] certificate)throws Exception{
        try(ByteArrayInputStream in=new ByteArrayInputStream(certificate)){
            return (X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
    }
    // Both sides run this only on a secure RFCOMM socket for the explicitly selected system bond.
    void exchange(Pipe pipe,String address)throws Exception{
        byte[] mine=identity().getCertificate(KEY).getEncoded();
        pipe.out.writeInt(MAGIC);pipe.out.writeShort(mine.length);pipe.out.write(mine);pipe.out.flush();
        if(pipe.in.readInt()!=MAGIC)throw new IOException("Несовместимая версия приложения");
        int length=pipe.in.readUnsignedShort();
        if(length==0||length>4096)throw new IOException("Некорректный сертификат");
        byte[] bytes=new byte[length];pipe.in.readFully(bytes);
        X509Certificate cert=parse(bytes);
        cert.checkValidity();cert.verify(cert.getPublicKey());
        String encoded=Base64.encodeToString(cert.getEncoded(),Base64.NO_WRAP);
        if(!address.equals(peer()))throw new IOException("Выбранное устройство изменилось");
        if(!encoded.equals(certificate()))pairing.edit().putString("certificate",encoded).apply();
        pipe.tick();
    }
    SSLContext tls(String peerCertificate)throws Exception{
        if(peerCertificate.isEmpty())throw new IOException("Сначала подключитесь по Bluetooth");
        KeyStore local=identity();
        KeyStore trusted=KeyStore.getInstance(KeyStore.getDefaultType());
        trusted.load(null,null);
        trusted.setCertificateEntry("paired",parse(Base64.decode(peerCertificate,Base64.DEFAULT)));
        KeyManagerFactory keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(local,null);
        TrustManagerFactory trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        SSLContext ssl=SSLContext.getInstance("TLS");
        ssl.init(keys.getKeyManagers(),trust.getTrustManagers(),null);
        return ssl;
    }
    Network wifi(){
        for(Network net:cm.getAllNetworks()){
            NetworkCapabilities c=cm.getNetworkCapabilities(net);
            if(c!=null&&c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))return net;
        }
        return null;
    }
    static InetAddress address(LinkProperties props){
        if(props!=null)for(LinkAddress a:props.getLinkAddresses())if(a.getAddress() instanceof Inet4Address)return a.getAddress();
        return null;
    }
    static InetAddress broadcast(InetAddress ip)throws Exception{
        NetworkInterface nic=NetworkInterface.getByInetAddress(ip);
        if(nic!=null)for(InterfaceAddress a:nic.getInterfaceAddresses())
            if(ip.equals(a.getAddress())&&a.getBroadcast()!=null)return a.getBroadcast();
        return InetAddress.getByName("255.255.255.255");
    }
    static final class Pipe implements Closeable {
        static final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
        final Closeable socket;
        final DataInputStream in;
        final DataOutputStream out;
        volatile long active=SystemClock.elapsedRealtime();
        final ScheduledFuture<?> timeout;
        Pipe(Closeable socket,InputStream input,OutputStream output){
            this.socket=socket;
            in=new DataInputStream(new BufferedInputStream(input,32768));
            out=new DataOutputStream(new BufferedOutputStream(output,32768));
            timeout=timer.scheduleAtFixedRate(()->{
                if(SystemClock.elapsedRealtime()-active>30000)Protocol.close(socket);
            },5,5,TimeUnit.SECONDS);
        }
        void tick(){active=SystemClock.elapsedRealtime();}
        public void close(){timeout.cancel(false);Protocol.close(socket);}
    }
}
