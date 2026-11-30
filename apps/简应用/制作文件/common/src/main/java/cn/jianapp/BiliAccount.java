package cn.jianapp;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Login credentials stay in app-private storage, encrypted with Android Keystore. */
final class BiliAccount {
    private static final String ALIAS="jianapp-bili-login-v1";
    private final File file;
    BiliAccount(Context c){file=new File(c.getNoBackupFilesDir(),"bili-login.enc");}
    private static javax.crypto.SecretKey key()throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(ALIAS))return (javax.crypto.SecretKey)ks.getKey(ALIAS,null);
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    synchronized String load(){
        if(!file.isFile())return "";
        try(DataInputStream in=new DataInputStream(new FileInputStream(file))){
            int n=in.readUnsignedByte();if(n!=12||file.length()>16384)throw new IOException();
            byte[] iv=new byte[n];in.readFully(iv);byte[] encrypted=new byte[(int)file.length()-1-n];in.readFully(encrypted);
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,iv));
            return new String(cipher.doFinal(encrypted),StandardCharsets.UTF_8);
        }catch(Exception e){clear();return "";}
    }
    synchronized void save(String cookie)throws Exception{
        if(cookie.length()>8192||cookie.indexOf('\r')>=0||cookie.indexOf('\n')>=0||!cookie.contains("SESSDATA="))throw new IOException("未收到完整的登录状态，请重新扫码。");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        byte[] encrypted=cipher.doFinal(cookie.getBytes(StandardCharsets.UTF_8)),iv=cipher.getIV();
        android.util.AtomicFile atomic=new android.util.AtomicFile(file);FileOutputStream out=null;
        try{out=atomic.startWrite();out.write(iv.length);out.write(iv);out.write(encrypted);atomic.finishWrite(out);}
        catch(Exception e){if(out!=null)atomic.failWrite(out);throw e;}
    }
    synchronized void clear(){new android.util.AtomicFile(file).delete();}
}
