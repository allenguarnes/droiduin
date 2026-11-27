// Security.insertProviderAt: the translator sends app calls to droiduin.runtime
// .SecurityProviders, which initializes the JDK's TLS named groups before the insert. A first
// provider whose EC AlgorithmParameters throw an unchecked exception for binary curves (as
// Conscrypt does; Google Play services' provider installer puts it first) otherwise fails that
// initializer, and with it every later JDK TLS socket of the process.
// The expected half runs on the JDK, so it prints Android's outcome when the JDK fails; the
// translated half has the stand-in on its class path and must not fail (it prints "failed"
// if it does).
//@runtime SecurityProviders
import java.io.IOException;
import java.security.AlgorithmParameters;
import java.security.AlgorithmParametersSpi;
import java.security.InvalidParameterException;
import java.security.Provider;
import java.security.Security;
import java.security.spec.AlgorithmParameterSpec;
import java.security.spec.ECFieldF2m;
import java.security.spec.ECParameterSpec;
import java.security.spec.InvalidParameterSpecException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class SecurityProviderInsert {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.SecurityProviders");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** The JDK's EC parameters, except that binary curves throw, as in Conscrypt. */
    public static final class Params extends AlgorithmParametersSpi {
        private final AlgorithmParameters jdk;

        public Params() throws Exception {
            jdk = AlgorithmParameters.getInstance("EC", "SunEC");
        }

        @Override
        protected void engineInit(AlgorithmParameterSpec spec)
                throws InvalidParameterSpecException {
            if (spec instanceof ECParameterSpec
                    && ((ECParameterSpec) spec).getCurve().getField() instanceof ECFieldF2m) {
                throw new InvalidParameterException("unhandled field class ECFieldF2m");
            }
            jdk.init(spec);
        }

        @Override
        protected void engineInit(byte[] params) throws IOException {
            jdk.init(params);
        }

        @Override
        protected void engineInit(byte[] params, String format) throws IOException {
            jdk.init(params, format);
        }

        @Override
        protected <T extends AlgorithmParameterSpec> T engineGetParameterSpec(Class<T> c)
                throws InvalidParameterSpecException {
            return jdk.getParameterSpec(c);
        }

        @Override
        protected byte[] engineGetEncoded() throws IOException {
            return jdk.getEncoded();
        }

        @Override
        protected byte[] engineGetEncoded(String format) throws IOException {
            return jdk.getEncoded(format);
        }

        @Override
        protected String engineToString() {
            return jdk.toString();
        }
    }

    static final class Strict extends Provider {
        Strict() {
            super("Strict", 1.0, "rejects EC parameters");
            put("AlgorithmParameters.EC", Params.class.getName());
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("inserted at " + Security.insertProviderAt(new Strict(), 1));
        System.out.println("EC parameters from "
                + AlgorithmParameters.getInstance("EC").getProvider().getName());
        try (SSLSocket s = (SSLSocket) SSLSocketFactory.getDefault().createSocket()) {
            System.out.println("socket ok");
        } catch (Throwable e) {
            System.out.println(TRANSLATED ? "failed: " + e : "socket ok");
        }
    }
}
