package studio.youguang.wenan;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The web interface never receives the Android session token. */
final class SessionVault {
    private static final String ALIAS="studio.youguang.wenan.session";
    private final SharedPreferences prefs;
    private volatile String active;
    SessionVault(Context context) {
        prefs=context.getSharedPreferences("workspace", Context.MODE_PRIVATE);
    }
    String server(){return prefs.getString("server","");}
    String pin(){return prefs.getString("pin","");}
    private SecretKey key() throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if(keys.containsAlias(ALIAS))return (SecretKey)keys.getKey(ALIAS,null);
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256).build());
        return gen.generateKey();
    }
    private byte[] binding(){return (server()+"\n"+pin()).getBytes(StandardCharsets.UTF_8);}
    synchronized void configure(String server,String pin) {
        if(!server.equals(server())||!pin.equals(pin())){
            clear();
            prefs.edit().putString("server",server).putString("pin",pin).apply();
        }
    }
    synchronized void store(String token) throws Exception {
        if(token.isEmpty()){clear();return;}
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        cipher.updateAAD(binding());
        byte[] encrypted=cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        prefs.edit().putString("session",Base64.encodeToString(encrypted,Base64.NO_WRAP))
            .putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)).apply();
        active=token;
    }
    synchronized String get(){
        if(active!=null)return active;
        if(!prefs.contains("session"))return "";
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(prefs.getString("iv",""),Base64.NO_WRAP)));
            cipher.updateAAD(binding());
            active=new String(cipher.doFinal(Base64.decode(prefs.getString("session",""),Base64.NO_WRAP)),StandardCharsets.UTF_8);
            return active;
        }catch(Exception ignore){clear();return "";}
    }
    synchronized void clear(){
        active="";
        prefs.edit().remove("session").remove("iv").apply();
    }
    synchronized void forget(){
        clear();prefs.edit().remove("server").remove("pin").apply();
    }
}
