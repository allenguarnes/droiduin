package droiduin.app;

/**
 * The system properties through which code detects Android, set as ART reports them before
 * any app code runs: the VM ({@code java.vm.*}: Dalvik 2.1.0, which has built-in multidex, so
 * MultiDex does nothing), the class library ({@code java.specification.*},
 * {@code java.vendor}, {@code java.runtime.name}), the ABI name ({@code os.arch}), the system
 * library path ({@code java.library.path}: Android's, not the host JDK's, which names the PC's
 * ABI in its dirs), the default HTTP user agent ({@code http.agent}), and Android's default
 * SAX parser factory
 * ({@code javax.xml.parsers.SAXParserFactory}: namespace-aware, see
 * {@link droiduin.runtime.SaxParserFactory}) and DOM factory
 * ({@code javax.xml.parsers.DocumentBuilderFactory}: no external DTDs, see
 * {@link droiduin.runtime.DocumentBuilderFactory}). Libraries choose their Android code paths
 * from these (OkHttp, Retrofit, libGDX, JNA, Kotlin's stdlib).
 *
 * <p>The JDK itself reads none of them after startup ({@code os.arch} is captured in
 * {@code StaticProperty} before main) except {@code SecurityConstants.PROVIDER_VER}, a
 * permission-check constant, which is initialized first so it keeps the JDK's version.
 * {@code java.version}, {@code java.home} and the other paths stay the host JDK's.
 */
final class VmProperties {
    private VmProperties() {
    }

    static void install() {
        try {
            Class.forName("sun.security.util.SecurityConstants");
        } catch (ClassNotFoundException e) {
            // A JDK without it reads nothing here.
        }
        System.setProperty("java.vm.name", "Dalvik");
        System.setProperty("java.vm.version", "2.1.0");
        System.setProperty("java.vm.vendor", "The Android Project");
        System.setProperty("java.vm.vendor.url", "http://www.android.com/");
        System.setProperty("java.vm.specification.name", "Dalvik Virtual Machine Specification");
        System.setProperty("java.vm.specification.vendor", "The Android Project");
        System.setProperty("java.vm.specification.version", "0.9");
        System.setProperty("java.specification.name", "Dalvik Core Library");
        System.setProperty("java.specification.vendor", "The Android Project");
        System.setProperty("java.specification.version", "0.9");
        System.setProperty("java.vendor", "The Android Project");
        System.setProperty("java.vendor.url", "http://www.android.com/");
        System.setProperty("java.runtime.name", "Android Runtime");
        // The VM's architecture, as Android's; aarch64 for an app the arm64 bridge runs
        // (the launcher's droiduin.app_abi), as ART's native bridge sets it for such an app.
        String arch = System.getProperty("os.arch");
        System.setProperty("os.arch",
                ("amd64".equals(arch) || "x86_64".equals(arch))
                        && System.getProperty("droiduin.app_abi") == null ? "x86_64" : "aarch64");
        System.setProperty("java.library.path", "/system/lib64:/system_ext/lib64");
        System.setProperty("javax.xml.parsers.SAXParserFactory",
                droiduin.runtime.SaxParserFactory.class.getName());
        System.setProperty("javax.xml.parsers.DocumentBuilderFactory",
                droiduin.runtime.DocumentBuilderFactory.class.getName());
        System.setProperty("http.agent", "Dalvik/2.1.0 (Linux; U; Android "
                + android.os.Build.VERSION.RELEASE + "; " + android.os.Build.MODEL + " Build/"
                + android.os.Build.ID + ")");
    }
}
