import java.security.AlgorithmParameters;
import java.security.InvalidAlgorithmParameterException;
import java.security.Security;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.interfaces.PBEKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PBEParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Password-based encryption of Android's {@code BC} provider under the provider list Droiduin
 * runs apps with: the PKCS#12 AES ciphers and key factories (SHA-1, SHA-256), OpenSSL's MD5
 * ones, their names, aliases and OIDs, {@code PKCS12PBE} parameters, and PBKDF2.
 *
 * <p>Every expected byte string comes from outside this implementation, the OpenSSL 3 CLI:
 * PKCS#12 keys and IVs from {@code openssl kdf -kdfopt digest:<SHA1|SHA256> -kdfopt
 * hexpass:<BMPString with 00 00> -kdfopt hexsalt:<salt> -kdfopt iter:<n> -kdfopt id:<1|2>
 * PKCS12KDF} (the "smeg"/"queeg" vectors are also the long-standing published PKCS#12 test
 * vectors), ciphertexts of {@code PT} from {@code openssl enc -aes-<bits>-cbc -K <key> -iv <iv>},
 * OpenSSL-family keys and ciphertexts from {@code openssl enc -aes-<bits>-cbc -md md5 -S <salt>
 * -pass pass:secret [-P]}, PBKDF2 from RFC 6070 and {@code openssl kdf ... PBKDF2}.
 */
public class BcPbeTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static byte[] hex(String s) {
        return HexFormat.of().parseHex(s.toLowerCase());
    }

    static final byte[] PT = "Droiduin PBE vector".getBytes();
    static final char[] PW = "pässwörd€".toCharArray();
    static final byte[] S1 = hex("0102030405060708");
    static final byte[] S2 = hex("000102030405060708090a0b0c0d0e0f");

    static SecretKey key(String alg, char[] pw, byte[] salt, int iterations) throws Exception {
        return SecretKeyFactory.getInstance(alg).generateSecret(
                new PBEKeySpec(pw, salt, iterations));
    }

    /** A factory key decrypts and encrypts OpenSSL's ciphertext, with the KDF's key and IV. */
    static void vector(String alg, char[] pw, byte[] salt, int iterations, String key, String iv,
            String ct) throws Exception {
        SecretKey k = key(alg, pw, salt, iterations);
        check(Arrays.equals(k.getEncoded(), hex(key)), alg + " key "
                + HexFormat.of().formatHex(k.getEncoded()));
        Cipher c = Cipher.getInstance(alg);
        c.init(Cipher.DECRYPT_MODE, k);
        check(Arrays.equals(c.getIV(), hex(iv)), alg + " iv");
        check(Arrays.equals(c.doFinal(hex(ct)), PT), alg + " decrypt");
        c.init(Cipher.ENCRYPT_MODE, k);
        check(Arrays.equals(c.doFinal(PT), hex(ct)), alg + " encrypt");

        // Two steps: a key from the password alone, then the salt and count at init.
        SecretKey p = SecretKeyFactory.getInstance(alg).generateSecret(new PBEKeySpec(pw));
        c.init(Cipher.DECRYPT_MODE, p, new PBEParameterSpec(salt, iterations));
        check(Arrays.equals(c.doFinal(hex(ct)), PT), alg + " two-step decrypt");
        AlgorithmParameters params = c.getParameters();
        // Bouncy Castle has PKCS12PBE parameters for its own names only, none for OpenSSL's.
        check(alg.endsWith("-OPENSSL") ? params == null : params != null && params.getParameterSpec(PBEParameterSpec.class)
                .getIterationCount() == iterations, alg + " parameters " + params);
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.security.properties",
                BcPbeTest.class.getResource("/META-INF/droiduin/java.security").toString());

        // Bouncy Castle's names resolve to BC without naming it, as on Android.
        for (String name : new String[] {"PBEWITHSHA1AND128BITAES-CBC-BC",
                "PBEWithSHA1And128BitAES-CBC-BC", "PBEWITHSHA-1AND256BITAES-CBC-BC",
                "PBEWITHSHAAND192BITAES-CBC-BC", "PBEWITHSHA256AND256BITAES-CBC-BC",
                "PBEWITHSHA-256AND128BITAES-BC", "1.3.6.1.4.1.22554.1.1.2.1.2",
                "OID.1.3.6.1.4.1.22554.1.2.1.2.1.42", "PBEWITHMD5AND256BITAES-CBC-OPENSSL"}) {
            check(SecretKeyFactory.getInstance(name).getProvider().getName().equals("BC"),
                    "key factory " + name);
            check(Cipher.getInstance(name).getProvider().getName().equals("BC"), "cipher " + name);
        }
        check(Cipher.getInstance("PBEWITHSHAAND128BITAES-BC").getProvider().getName()
                .equals("BC"), "cipher short alias");
        check(AlgorithmParameters.getInstance("1.3.6.1.4.1.22554.1.2.1.2.1.22").getAlgorithm()
                .equals("1.3.6.1.4.1.22554.1.2.1.2.1.22"), "parameters OID");
        check(AlgorithmParameters.getInstance("PBEWITHSHA-1AND128BITAES-CBC-BC").getProvider()
                .getName().equals("BC"), "parameters alias");
        // An algorithm the JDK's providers also offer comes from them, BC being last.
        check(!SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").getProvider().getName()
                .equals("BC"), "PBKDF2 without provider");

        // The published PKCS#12 SHA-1 vectors (RFC 7292 KDF, ID 1 key and ID 2 IV prefix).
        for (String[] v : new String[][] {
                {"smeg", "0A58CF64530D823F", "1", "8AAAE6297B6CB04642AB5B077851284EB7128F1A2A7FBCA3",
                    "79993DFE048D3B76"},
                {"queeg", "1682C0FC5B3F7EC5", "1000",
                    "483DD6E919D7DE2E8E648BA8F862F3FBFBDC2BCB2C02957F", "9D461D1B00355C50"}}) {
            SecretKey k = key("PBEWithSHAAnd192BitAES-CBC-BC", v[0].toCharArray(), hex(v[1]),
                    Integer.parseInt(v[2]));
            check(Arrays.equals(k.getEncoded(), hex(v[3])), "PKCS#12 key " + v[0]);
            Cipher c = Cipher.getInstance("PBEWithSHAAnd192BitAES-CBC-BC");
            c.init(Cipher.ENCRYPT_MODE, k);
            check(Arrays.equals(Arrays.copyOf(c.getIV(), 8), hex(v[4])), "PKCS#12 IV " + v[0]);
        }

        vector("PBEWITHSHA1AND128BITAES-CBC-BC", "password".toCharArray(), S1, 1024,
                "00191210DDC2ED6768D2095BC40C2FAD", "AE76423CAA3CA0D417E5E6DAD0803131",
                "c061321df0985a0bf342a4fac1485c8542d56e0acedea09a2b7c9623361c4568");
        vector("PBEWITHSHAAND256BITAES-CBC-BC", PW, S2, 2000,
                "C9EECD2307AE6C79FD183EFFAAE89002017BF08D6DB1345B10473D896286E662",
                "6548FC1806B639685F2A3CB3C2A56026",
                "2010d841884369f5a93916062e9cfc9cc0fe68318f057b667b5345e5d6920896");
        vector("PBEWITHSHA256AND256BITAES-CBC-BC", PW, S2, 2000,
                "D34B560BC358B1CA0562992D3E94135B19B323E8D7FB532E144C5CC7FF32683E",
                "0674496E41D5EB8A77CC03A4A095A28E",
                "ebc59a8fa7421f16fd8e0ccdc087e605b1d980a0184c4cc35d214af50a853ff7");
        vector("PBEWITHSHA-256AND192BITAES-CBC-BC", PW, S2, 2000,
                "D34B560BC358B1CA0562992D3E94135B19B323E8D7FB532E",
                "0674496E41D5EB8A77CC03A4A095A28E",
                "62afa3f50f0e53a73c0aa299b91a708ca1bad8303f423983272622ca1ff5f703");
        vector("PBEWITHMD5AND128BITAES-CBC-OPENSSL", "secret".toCharArray(), S1, 1,
                "C9E5A1BD216DBE1317E230CEF48F38EE", "7F0E17AD64022144BCCEC4A1AA2879AB",
                "dd1a223a8963b05b3af97e222c2be0ce573df0027328454dc4a0d733f84a26b8");
        vector("PBEWITHMD5AND256BITAES-CBC-OPENSSL", "secret".toCharArray(), S1, 5,
                "C9E5A1BD216DBE1317E230CEF48F38EE7F0E17AD64022144BCCEC4A1AA2879AB",
                "E24B32BBBC4EF02ECBCB6576523AD893",
                "07aba12f07bd329471fd98458944d386fa27f581770fa964084ffcf71f0dd048");

        // The key as Bouncy Castle's BCPBEKey: from a password alone, its PKCS#12 bytes.
        String alg = "PBEWITHSHAAND128BITAES-CBC-BC";
        SecretKey p = SecretKeyFactory.getInstance(alg).generateSecret(
                new PBEKeySpec("ab".toCharArray()));
        check(p.getAlgorithm().equals("PBEWithSHA1And128BitAES-CBC-BC"), "algorithm "
                + p.getAlgorithm());
        check(p.getFormat().equals("RAW"), "format");
        check(Arrays.equals(p.getEncoded(), hex("006100620000")), "password bytes");
        check(p instanceof PBEKey k && k.getSalt() == null
                && Arrays.equals(k.getPassword(), "ab".toCharArray()), "PBEKey");
        check(SecretKeyFactory.getInstance("PBEWITHSHA256AND128BITAES-CBC-BC")
                .generateSecret(new PBEKeySpec(PW, S2, 2000)).getAlgorithm()
                .equals("PBEWithSHA256And128BitAES-CBC-BC"), "SHA-256 algorithm");
        // Named with BC, so the JCA hands back the provider's own exceptions.
        Cipher c = Cipher.getInstance(alg, "BC");
        try {
            c.init(Cipher.ENCRYPT_MODE, p);
            check(false, "password-only key without parameters");
        } catch (java.security.InvalidKeyException e) {
            check(e.getMessage().contains("PBE parameters"), e.toString());
        }
        // A raw PKCS#12 password with parameters, as Bouncy Castle takes any secret key.
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(
                hex("00700061007300730077006f007200640000"), alg),
                new PBEParameterSpec(S1, 1024));
        check(Arrays.equals(c.doFinal(hex(
                "c061321df0985a0bf342a4fac1485c8542d56e0acedea09a2b7c9623361c4568")), PT),
                "raw password key");
        // A plain AES key is refused by the PKCS#12 cipher and taken by the OpenSSL one.
        try {
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(new byte[16], "AES"));
            check(false, "plain key in PKCS#12 cipher");
        } catch (java.security.InvalidKeyException e) {
            check(e.getMessage().equals("Algorithm requires a PBE key"), e.toString());
        }
        Cipher o = Cipher.getInstance("PBEWITHMD5AND128BITAES-CBC-OPENSSL", "BC");
        o.init(Cipher.DECRYPT_MODE, new SecretKeySpec(hex("C9E5A1BD216DBE1317E230CEF48F38EE"),
                "AES"), new IvParameterSpec(hex("7F0E17AD64022144BCCEC4A1AA2879AB")));
        check(Arrays.equals(o.doFinal(hex(
                "dd1a223a8963b05b3af97e222c2be0ce573df0027328454dc4a0d733f84a26b8")), PT),
                "OpenSSL cipher with plain key");
        try {
            o.init(Cipher.DECRYPT_MODE, new SecretKeySpec(new byte[16], "AES"));
            check(false, "decrypt without IV");
        } catch (java.security.InvalidKeyException e) {
            check(e.getMessage().contains("No IV"), e.toString());
        }

        // PKCS12PBE parameters: DER SEQUENCE { OCTET STRING, INTEGER }, both ways.
        AlgorithmParameters ap = AlgorithmParameters.getInstance(alg);
        ap.init(new PBEParameterSpec(S1, 1024));
        check(Arrays.equals(ap.getEncoded(), hex("300e04080102030405060708020204 00".replace(" ",
                ""))), "encoded " + HexFormat.of().formatHex(ap.getEncoded()));
        AlgorithmParameters back = AlgorithmParameters.getInstance("PKCS12PBE");
        back.init(ap.getEncoded());
        PBEParameterSpec spec = back.getParameterSpec(PBEParameterSpec.class);
        check(Arrays.equals(spec.getSalt(), S1) && spec.getIterationCount() == 1024, "decoded");
        Cipher fromParams = Cipher.getInstance(alg);
        fromParams.init(Cipher.DECRYPT_MODE, p, back);
        check(fromParams.getParameters() == back, "parameters kept");

        // PBKDF2 under BC's names: RFC 6070 and OpenSSL vectors.
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1", "BC");
        SecretKey d = f.generateSecret(new PBEKeySpec("password".toCharArray(),
                "salt".getBytes(), 4096, 160));
        check(Arrays.equals(d.getEncoded(), hex("4b007901b765489abead49d926f721d065a429c1")),
                "PBKDF2 SHA-1");
        check(d.getAlgorithm().equals("PBKDF2WithHmacSHA1"), "PBKDF2 algorithm");
        check(Arrays.equals(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256", "BC")
                .generateSecret(new PBEKeySpec("password".toCharArray(), "salt".getBytes(),
                        4096, 256)).getEncoded(),
                hex("C5E478D59288C841AA530DB6845C4C8D962893A001CE4E11A4963873AA98134A")),
                "PBKDF2 SHA-256");
        check(Arrays.equals(SecretKeyFactory.getInstance("PBKDF2withASCII", "BC")
                .generateSecret(new PBEKeySpec(PW, S2, 1000, 160)).getEncoded(),
                hex("CAC690A5030B0951697C983DB5462DA334C7C23D")), "PBKDF2 8-bit");
        check(Arrays.equals(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1AndUTF8", "BC")
                .generateSecret(new PBEKeySpec(PW, S2, 1000, 160)).getEncoded(),
                hex("23B4A12B299383F90810B45125F267AEF4E047A0")), "PBKDF2 UTF-8");
        check(Security.getProvider("BC").getService("SecretKeyFactory",
                "PBEWithHmacSHA256AndAES_128") == null, "PBES2 factories left out");

        System.out.println("ok BcPbeTest");
    }
}
