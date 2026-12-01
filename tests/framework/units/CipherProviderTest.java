import droiduin.security.CipherProvider;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Ciphers under Android's (Conscrypt's) names and parameters: PKCS7Padding as PKCS5Padding
 * for AES (ECB, CBC) and DESede (CBC), bytes for bytes, and AES-GCM taking its nonce as an
 * IvParameterSpec.
 */
public class CipherProviderTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    /** Encrypts with {@code android} from our provider and decrypts with {@code jdk}. */
    static void same(CipherProvider p, String android, String jdk, String alg, int keyBytes,
            boolean iv) throws Exception {
        SecretKeySpec key = new SecretKeySpec(new byte[keyBytes], alg);
        IvParameterSpec spec = new IvParameterSpec(new byte[alg.equals("AES") ? 16 : 8]);
        Cipher c = Cipher.getInstance(android, p);
        Cipher j = Cipher.getInstance(jdk);
        byte[] text = "seventeen bytes!!".getBytes("UTF-8");
        if (iv) {
            c.init(Cipher.ENCRYPT_MODE, key, spec);
            j.init(Cipher.DECRYPT_MODE, key, spec);
        } else {
            c.init(Cipher.ENCRYPT_MODE, key);
            j.init(Cipher.DECRYPT_MODE, key);
        }
        check(Arrays.equals(j.doFinal(c.doFinal(text)), text), android);
    }

    public static void main(String[] args) throws Exception {
        CipherProvider p = new CipherProvider();
        same(p, "AES/ECB/PKCS7Padding", "AES/ECB/PKCS5Padding", "AES", 16, false);
        same(p, "aes/cbc/pkcs7padding", "AES/CBC/PKCS5Padding", "AES", 32, true);
        same(p, "DESede/CBC/PKCS7Padding", "DESede/CBC/PKCS5Padding", "DESede", 24, true);

        SecretKeySpec key = new SecretKeySpec(new byte[16], "AES");
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding", p);
        byte[] nonce = new byte[12];
        gcm.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(nonce));
        byte[] box = gcm.doFinal("note".getBytes("UTF-8"));
        gcm.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(nonce));
        check(new String(gcm.doFinal(box), "UTF-8").equals("note"), "GCM with an IV spec");
        System.out.println("ok: CipherProvider");
    }
}
