package com.brouken.player;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import org.json.JSONObject;

/** Local reference only. The private key never leaves Android Keystore. */
final class FlowTrust {
    private static final String ALIAS="flow-pairing-v1";
    private static KeyStore store()throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
    static String publicKey() throws Exception {
        KeyStore keys=store();
        if(!keys.containsAlias(ALIAS)){
            KeyPairGenerator generator=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build());
            generator.generateKeyPair();
        }
        return Base64.encodeToString(store().getCertificate(ALIAS).getPublicKey().getEncoded(),Base64.NO_WRAP);
    }
    static String sign(String text)throws Exception{
        Signature signature=Signature.getInstance("SHA256withECDSA");
        signature.initSign((PrivateKey)store().getKey(ALIAS,null));
        signature.update(text.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(signature.sign(),Base64.NO_WRAP);
    }
    static AtomicFile file(Context c){return new AtomicFile(new File(c.getNoBackupFilesDir(),"flow-pair.json"));}
    static void save(Context c,String base,String server,String device)throws Exception{
        if(!base.startsWith("https://") || !server.matches("[A-Z2-7]{16,64}"))throw new IOException();
        byte[] data=new JSONObject().put("base",base).put("server",server).put("id",device)
            .toString().getBytes(StandardCharsets.UTF_8);
        AtomicFile f=file(c);
        FileOutputStream stream=f.startWrite();
        try{stream.write(data);f.finishWrite(stream);}catch(Exception ex){f.failWrite(stream);throw ex;}
    }
    static void forget(Context c){
        file(c).delete();
        try{store().deleteEntry(ALIAS);}catch(Exception ignored){}
    }
}