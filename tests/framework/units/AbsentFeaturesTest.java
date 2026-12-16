import android.drm.DrmManagerClient;
import android.drm.DrmStore;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricManager.Authenticators;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.fingerprint.FingerprintManager;
import android.hardware.usb.UsbManager;
import android.os.CancellationSignal;
import android.os.Parcel;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.view.ActionMode;
import android.view.FrameMetrics;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.autofill.AutofillId;
import android.view.contentcapture.ContentCaptureContext;
import android.view.translation.TranslationRequestValue;
import android.view.translation.TranslationResponseValue;
import android.view.translation.ViewTranslationRequest;
import android.view.translation.ViewTranslationResponse;

import java.util.ArrayList;
import java.util.concurrent.Executor;

/**
 * Platform features a desktop lacks, answered as AOSP does without them: biometrics (no
 * hardware, no screen lock), quick settings tiles (no status bar), printing (no print service), DRM (no plug-ins), USB (nothing
 * connected), performance hints (no HAL); and the value classes of network service
 * discovery, print, translation, content capture, frame metrics, action modes, USB devices,
 * credential requests, profiling, sync fences and accessibility windows.
 */
public class AbsentFeaturesTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static String thrown(Runnable r) {
        try {
            r.run();
            return "none";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) throws Exception {
        biometrics();
        print();
        translation();
        values();
        moreValues();
        hintsAndNsd();
        statusBar();
        vibration();
        System.out.println("ok AbsentFeaturesTest");
    }

    static void biometrics() throws Exception {
        BiometricManager bm = BiometricManager.get();
        check(bm.canAuthenticate() == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, "weak");
        check(bm.canAuthenticate(Authenticators.BIOMETRIC_STRONG)
                == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, "strong");
        check(bm.canAuthenticate(Authenticators.BIOMETRIC_WEAK | Authenticators.DEVICE_CREDENTIAL)
                == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, "credential");
        check(bm.getLastAuthenticationTime(Authenticators.BIOMETRIC_STRONG)
                == BiometricManager.BIOMETRIC_NO_AUTHENTICATION, "last time");
        check(thrown(() -> bm.getLastAuthenticationTime(Authenticators.BIOMETRIC_WEAK))
                .equals("IllegalArgumentException"), "last time weak");

        Executor direct = Runnable::run;
        check(thrown(() -> new BiometricPrompt.Builder(null).build())
                .equals("IllegalArgumentException"), "no title");
        check(thrown(() -> new BiometricPrompt.Builder(null).setTitle("t").build())
                .equals("IllegalArgumentException"), "no negative");
        check(thrown(() -> new BiometricPrompt.Builder(null).setTitle("t")
                .setNegativeButton("no", direct, (d, w) -> {})
                .setAllowedAuthenticators(Authenticators.DEVICE_CREDENTIAL).build())
                .equals("IllegalArgumentException"), "negative and credential");
        BiometricPrompt prompt = new BiometricPrompt.Builder(null).setTitle("Unlock")
                .setSubtitle("sub").setNegativeButton("Cancel", direct, (d, w) -> {}).build();
        check("Unlock".contentEquals(prompt.getTitle()) && "Cancel".contentEquals(
                prompt.getNegativeButtonText()) && prompt.isConfirmationRequired(), "getters");

        ArrayList<String> errors = new ArrayList<>();
        BiometricPrompt.AuthenticationCallback cb = new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationError(int code, CharSequence message) {
                errors.add(code + ":" + message);
            }
        };
        prompt.authenticate(new CancellationSignal(), direct, cb);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        BiometricPrompt.CryptoObject crypto = new BiometricPrompt.CryptoObject(cipher);
        check(crypto.getCipher() == cipher && crypto.getMac() == null
                && crypto.getSignature() == null, "crypto object");
        prompt.authenticate(crypto, new CancellationSignal(), direct, cb);
        CancellationSignal cancelled = new CancellationSignal();
        cancelled.cancel();
        prompt.authenticate(cancelled, direct, cb);
        new BiometricPrompt.Builder(null).setTitle("t")
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK
                        | Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(new CancellationSignal(), direct, cb);
        check(errors.toString().equals("[12:Biometric hardware unavailable, "
                + "12:Biometric hardware unavailable, 14:No screen lock set]"), "errors " + errors);
        check(thrown(() -> new BiometricPrompt.Builder(null).setTitle("t")
                .setNegativeButton("n", direct, (d, w) -> {})
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK).build()
                .authenticate(crypto, new CancellationSignal(), direct, cb))
                .equals("IllegalArgumentException"), "weak with crypto");

        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        FingerprintManager.CryptoObject fp = new FingerprintManager.CryptoObject(mac);
        check(fp.getMac() == mac && fp.getCipher() == null, "fingerprint crypto");
    }

    static void print() {
        PrintAttributes attrs = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape())
                .setResolution(new PrintAttributes.Resolution("r", "300 dpi", 300, 300))
                .setMinMargins(new PrintAttributes.Margins(100, 200, 300, 400))
                .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME).build();
        PrintAttributes.MediaSize a4 = attrs.getMediaSize();
        check(a4.getWidthMils() == 11690 && a4.getHeightMils() == 8270 && !a4.isPortrait()
                && a4.getId().equals("ISO_A4") && a4.asPortrait().equals(
                        PrintAttributes.MediaSize.ISO_A4), "media size " + a4);
        check("ISO A4".equals(PrintAttributes.MediaSize.ISO_A4.getLabel(null))
                && "Letter".equals(PrintAttributes.MediaSize.NA_LETTER.getLabel(null)), "labels");
        check(attrs.getMinMargins().getTopMils() == 200 && attrs.getColorMode() == 1
                && attrs.getDuplexMode() == 0, "attributes");
        check(thrown(() -> new PrintAttributes.Builder().setColorMode(3))
                .equals("IllegalArgumentException"), "bad color mode");
        Parcel p = Parcel.obtain();
        attrs.writeToParcel(p, 0);
        p.setDataPosition(0);
        check(PrintAttributes.CREATOR.createFromParcel(p).equals(attrs), "attributes parcel");

        PrintDocumentInfo info = new PrintDocumentInfo.Builder("doc.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(3).build();
        check(info.getName().equals("doc.pdf") && info.getPageCount() == 3
                && info.getContentType() == 0 && info.getDataSize() == 0, "info");
        check(thrown(() -> new PrintDocumentInfo.Builder("").build())
                .equals("IllegalArgumentException"), "empty name");
        check(PageRange.ALL_PAGES.getStart() == 0 && new PageRange(1, 2).getEnd() == 2, "range");
        check(thrown(() -> new PageRange(3, 1)).equals("IllegalArgumentException"), "bad range");

        PrintManager pm = PrintManager.get();
        check(pm.print("job", null, null) == null && pm.getPrintJobs().isEmpty()
                && !pm.isPrintServiceEnabled(null), "no print service");
    }

    static void translation() {
        AutofillId id = new AutofillId(7);
        ViewTranslationRequest req = new ViewTranslationRequest.Builder(id)
                .setValue(ViewTranslationRequest.ID_TEXT, TranslationRequestValue.forText("hi"))
                .build();
        check(req.getAutofillId().equals(id) && req.getKeys().size() == 1
                && "hi".contentEquals(req.getValue(ViewTranslationRequest.ID_TEXT).getText()),
                "request");
        check(thrown(() -> req.getValue("x")).equals("IllegalArgumentException"), "missing key");
        ViewTranslationRequest virtual = new ViewTranslationRequest.Builder(id, 5).build();
        check(virtual.getAutofillId().isVirtual()
                && virtual.getAutofillId().getViewId() == 7, "virtual " + virtual.getAutofillId());

        TranslationResponseValue value = new TranslationResponseValue.Builder(
                TranslationResponseValue.STATUS_SUCCESS).setText("hola").build();
        ViewTranslationResponse resp = new ViewTranslationResponse.Builder(id)
                .setValue(ViewTranslationRequest.ID_TEXT, value).build();
        check("hola".contentEquals(resp.getValue(ViewTranslationRequest.ID_TEXT).getText())
                && value.getExtras().isEmpty() && value.getTransliteration() == null, "response");
        check(TranslationResponseValue.forError().getStatusCode()
                == TranslationResponseValue.STATUS_ERROR, "error value");

        Parcel p = Parcel.obtain();
        req.writeToParcel(p, 0);
        p.setDataPosition(0);
        ViewTranslationRequest back = ViewTranslationRequest.CREATOR.createFromParcel(p);
        check("hi".contentEquals(back.getValue(ViewTranslationRequest.ID_TEXT).getText()),
                "request parcel");

        ContentCaptureContext ctx = ContentCaptureContext.forLocusId("chat");
        check(ctx.getLocusId().getId().equals("chat") && ctx.getExtras() == null, "capture ctx");
    }

    static void values() {
        FrameMetrics m = new FrameMetrics();
        m.mTimingData[2] = 1000; // intended vsync
        m.mTimingData[3] = 1100; // vsync
        m.mTimingData[5] = 1200; // handle input start
        m.mTimingData[16] = 5000; // frame completed
        check(m.getMetric(FrameMetrics.TOTAL_DURATION) == 4000
                && m.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) == 200
                && m.getMetric(FrameMetrics.VSYNC_TIMESTAMP) == 1100
                && m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0
                && m.getMetric(99) == -1
                && new FrameMetrics(m).getMetric(FrameMetrics.TOTAL_DURATION) == 4000, "metrics");

        ActionMode mode = new ActionMode() {
            @Override public void setTitle(CharSequence t) {}
            @Override public void setTitle(int r) {}
            @Override public void setSubtitle(CharSequence t) {}
            @Override public void setSubtitle(int r) {}
            @Override public void setCustomView(View v) {}
            @Override public void invalidate() {}
            @Override public void finish() {}
            @Override public Menu getMenu() { return null; }
            @Override public CharSequence getTitle() { return null; }
            @Override public CharSequence getSubtitle() { return null; }
            @Override public View getCustomView() { return null; }
            @Override public MenuInflater getMenuInflater() { return null; }
        };
        mode.setType(ActionMode.TYPE_FLOATING);
        mode.setTag("t");
        mode.setTitleOptionalHint(true);
        mode.invalidateContentRect();
        mode.hide(ActionMode.DEFAULT_HIDE_DURATION);
        check(mode.getType() == ActionMode.TYPE_FLOATING && "t".equals(mode.getTag())
                && mode.getTitleOptionalHint() && !mode.isTitleOptional(), "action mode");

        check(SoundEffectConstants.getContantForFocusDirection(View.FOCUS_FORWARD)
                == SoundEffectConstants.NAVIGATION_DOWN
                && SoundEffectConstants.getConstantForFocusDirection(View.FOCUS_LEFT, true)
                == SoundEffectConstants.NAVIGATION_REPEAT_LEFT, "sound effects");
        check(thrown(() -> SoundEffectConstants.getContantForFocusDirection(0))
                .equals("IllegalArgumentException"), "bad direction");

        DrmManagerClient drm = new DrmManagerClient(null);
        check(!drm.canHandle("/a.dcf", null) && drm.getAvailableDrmEngines().length == 0
                && drm.checkRightsStatus("/a.dcf") == DrmStore.RightsStatus.RIGHTS_INVALID
                && drm.getOriginalMimeType("/a.dcf").isEmpty()
                && drm.getConstraints("/a.dcf", DrmStore.Action.PLAY) == null
                && drm.removeRights("/a.dcf") == DrmManagerClient.ERROR_UNKNOWN, "drm");
        check(thrown(() -> drm.canHandle("", "")).equals("IllegalArgumentException")
                && thrown(() -> drm.checkRightsStatus("/a", 99))
                .equals("IllegalArgumentException"), "drm arguments");
        drm.release();

        check(UsbManager.create(null).getDeviceList().isEmpty()
                && UsbManager.create(null).getAccessoryList() == null, "usb");
    }

    static void moreValues() throws Exception {
        // A USB device as a USB service would parcel it: interfaces, endpoints and the serial.
        android.hardware.usb.UsbEndpoint ep = parcelled(android.hardware.usb.UsbEndpoint.CREATOR,
                p -> { p.writeInt(0x81); p.writeInt(2); p.writeInt(512); p.writeInt(0); });
        check(ep.getDirection() == android.hardware.usb.UsbConstants.USB_DIR_IN
                && ep.getEndpointNumber() == 1 && ep.getType() == 2, "usb endpoint");
        check(android.hardware.usb.UsbDevice.getDeviceId("/dev/bus/usb/001/004") == 1004
                && android.hardware.usb.UsbDevice.getDeviceName(2003).equals("/dev/bus/usb/002/003"),
                "usb device ids");

        // Credential requests are values; the service stays absent.
        android.os.Bundle data = new android.os.Bundle();
        data.putString("k", "v");
        android.credentials.CredentialOption option = new android.credentials.CredentialOption
                .Builder("password", data, new android.os.Bundle()).setIsSystemProviderRequired(true)
                .build();
        android.credentials.GetCredentialRequest get = new android.credentials.GetCredentialRequest
                .Builder(new android.os.Bundle()).addCredentialOption(option).build();
        check(get.getCredentialOptions().size() == 1
                && get.getCredentialOptions().get(0).getType().equals("password")
                && get.getCredentialOptions().get(0).isSystemProviderRequired()
                && "v".equals(get.getCredentialOptions().get(0).getCredentialRetrievalData()
                        .getString("k")), "credential option");
        check(thrown(() -> new android.credentials.CredentialOption.Builder("", data, data))
                .equals("IllegalArgumentException"), "empty credential type");
        android.credentials.Credential credential = new android.credentials.Credential("t", data);
        check(new android.credentials.GetCredentialResponse(credential).getCredential().getType()
                .equals("t") && new android.credentials.GetCredentialException("x", "m").getType()
                .equals("x"), "credential response");

        // Profiling without a service.
        android.os.ProfilingTrigger trigger = new android.os.ProfilingTrigger.Builder(
                android.os.ProfilingTrigger.TRIGGER_TYPE_ANR).setRateLimitingPeriodHours(3).build();
        check(trigger.getTriggerType() == 2 && trigger.getRateLimitingPeriodHours() == 3
                && thrown(() -> new android.os.ProfilingTrigger.Builder(9))
                        .equals("IllegalArgumentException"), "profiling trigger");

        // An empty sync fence counts as signaled.
        android.hardware.SyncFence fence = parcelled(android.hardware.SyncFence.CREATOR,
                p -> p.writeBoolean(false));
        check(!fence.isValid() && fence.awaitForever()
                && fence.getSignalTime() == android.hardware.SyncFence.SIGNAL_TIME_INVALID, "fence");

        // Accessibility windows: values without a connection.
        android.view.accessibility.AccessibilityWindowInfo w =
                android.view.accessibility.AccessibilityWindowInfo.obtain();
        android.graphics.Rect bounds = new android.graphics.Rect(1, 2, 3, 4);
        w.getBoundsInScreen(bounds);
        check(w.getId() == -1 && w.getRoot() == null && w.getParent() == null
                && w.getChildCount() == 0 && bounds.isEmpty() && !w.isActive()
                && w.getType() == -1, "accessibility window " + w);
    }

    static void hintsAndNsd() {
        android.os.PerformanceHintManager hints = android.os.PerformanceHintManager.get();
        check(hints.createHintSession(new int[] {1}, 16_000_000) == null
                && hints.getPreferredUpdateRateNanos() == -1, "hint session");
        check(thrown(() -> hints.createHintSession(new int[0], 1))
                .equals("IllegalArgumentException"), "hint session without threads");

        android.net.nsd.NsdServiceInfo info = new android.net.nsd.NsdServiceInfo();
        info.setServiceName("printer");
        info.setServiceType("_ipp._tcp");
        info.setPort(631);
        info.setAttribute("rp", "ipp/print");
        info.setAttribute("color", (String) null);
        check(thrown(() -> info.setAttribute("a=b", "x")).equals("IllegalArgumentException"),
                "attribute key with =");
        info.setHostAddresses(java.util.List.of(java.net.InetAddress.getLoopbackAddress()));
        android.net.nsd.NsdServiceInfo back = parcelled(android.net.nsd.NsdServiceInfo.CREATOR,
                p -> info.writeToParcel(p, 0));
        check("printer".equals(back.getServiceName()) && back.getPort() == 631
                && "_ipp._tcp".equals(back.getServiceType())
                && "ipp/print".equals(new String(back.getAttributes().get("rp")))
                && back.getAttributes().containsKey("color")
                && back.getAttributes().get("color") == null
                && back.getHost().isLoopbackAddress(), "nsd parcel " + back);
    }

    interface Writer {
        void write(Parcel p);
    }

    static <T> T parcelled(android.os.Parcelable.Creator<T> creator, Writer writer) {
        Parcel p = Parcel.obtain();
        writer.write(p);
        p.setDataPosition(0);
        T t = creator.createFromParcel(p);
        p.recycle();
        return t;
    }

    /** No status bar: a tile of the app's own is refused as AOSP does without the service. */
    /** Vibration compositions are checked as AOSP checks them; nothing plays them. */
    static void vibration() {
        check(android.os.VibrationEffect.startComposition()
                .addPrimitive(android.os.VibrationEffect.Composition.PRIMITIVE_TICK, 0.5f)
                .addPrimitive(android.os.VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 20)
                .compose() != null, "composition");
        check(thrown(() -> android.os.VibrationEffect.startComposition().compose())
                .equals("IllegalStateException"), "empty composition");
        check(thrown(() -> android.os.VibrationEffect.startComposition().addPrimitive(9))
                .equals("IllegalArgumentException"), "unknown primitive");
        check(thrown(() -> android.os.VibrationEffect.startComposition().addPrimitive(1, 2f))
                .equals("IllegalArgumentException"), "scale over 1");
        check(thrown(() -> android.os.VibrationEffect.startComposition().addPrimitive(1, 1f, -1))
                .equals("IllegalArgumentException"), "negative delay");
        check(android.hardware.DataSpace.pack(android.hardware.DataSpace.STANDARD_BT709,
                android.hardware.DataSpace.TRANSFER_SRGB, android.hardware.DataSpace.RANGE_FULL)
                == android.hardware.DataSpace.DATASPACE_SRGB, "data space");
    }

    static void statusBar() {
        android.content.Context context = new android.content.ContextWrapper(null) {
            @Override
            public String getPackageName() {
                return "com.example.app";
            }
        };
        android.app.StatusBarManager bar = android.app.StatusBarManager.create(context);
        int[] got = {-1};
        android.graphics.drawable.Icon icon =
                android.graphics.drawable.Icon.createWithResource("com.example.app", 1);
        bar.requestAddTileService(new android.content.ComponentName("com.example.app", "T"),
                "tile", icon, Runnable::run, r -> got[0] = r);
        check(got[0] == android.app.StatusBarManager.TILE_ADD_REQUEST_ERROR_NO_STATUS_BAR_SERVICE,
                "own tile: " + got[0]);
        bar.requestAddTileService(new android.content.ComponentName("com.other", "T"),
                "tile", icon, Runnable::run, r -> got[0] = r);
        check(got[0] == android.app.StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE,
                "other tile: " + got[0]);
        check(thrown(() -> bar.canLaunchCaptureContentActivityForNote(null))
                .equals("NullPointerException"), "note needs an activity");
        android.view.WindowManager wm = (android.view.WindowManager)
                java.lang.reflect.Proxy.newProxyInstance(
                        android.view.WindowManager.class.getClassLoader(),
                        new Class<?>[] { android.view.WindowManager.class },
                        (p, m, a) -> m.isDefault()
                                ? java.lang.reflect.InvocationHandler.invokeDefault(p, m, a)
                                : null);
        check(wm.addScreenRecordingCallback(Runnable::run, state -> { })
                == android.view.WindowManager.SCREEN_RECORDING_STATE_NOT_VISIBLE,
                "screen recording callback");
    }
}
