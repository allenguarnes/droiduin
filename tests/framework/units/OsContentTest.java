import android.accounts.Account;
import android.app.Notification;
import android.app.PictureInPictureParams;
import android.app.RemoteInput;
import android.content.ContentProvider;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentValues;
import android.content.Intent;
import android.content.LocusId;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.ParcelUuid;
import android.os.ResultReceiver;
import android.util.Rational;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

/**
 * Small android.os/app/content value classes: Rational, Account, batches of provider
 * operations with back references, ResultReceiver through a parcel, ParcelUuid, LocusId,
 * picture-in-picture params, ProgressStyle and RemoteInput data results; AssistContent,
 * ChooserTarget, GeomagneticField and the legacy KeyPairGeneratorSpec builder.
 */
public class OsContentTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    /** A provider whose inserts return content://t/rows/<n> and record the values. */
    static final class Rows extends ContentProvider {
        final ArrayList<ContentValues> inserted = new ArrayList<>();

        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
        @Override public String getType(Uri u) { return null; }
        @Override public int delete(Uri u, String s, String[] a) { return 0; }
        @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 3; }

        @Override
        public Uri insert(Uri u, ContentValues v) {
            inserted.add(v);
            return Uri.withAppendedPath(u, String.valueOf(inserted.size() + 40));
        }
    }

    public static void main(String[] args) throws Exception {
        Rational r = new Rational(2, -4);
        check(r.getNumerator() == -1 && r.getDenominator() == 2 && r.floatValue() == -0.5f,
                "rational " + r);
        check(Rational.parseRational("3:4").equals(new Rational(6, 8)) && r.compareTo(Rational.ZERO) < 0
                && new Rational(1, 0).isInfinite(), "rational parse/compare");

        Account a = new Account("ada", "com.example");
        Parcel p = Parcel.obtain();
        a.writeToParcel(p, 0);
        p.setDataPosition(0);
        check(Account.CREATOR.createFromParcel(p).equals(a)
                && "Account {name=ada, type=com.example}".equals(a.toString()), "account");
        try {
            new Account("", "t");
            check(false, "empty account name");
        } catch (IllegalArgumentException expected) {
        }

        Rows rows = new Rows();
        Uri base = Uri.parse("content://t/rows");
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ops.add(ContentProviderOperation.newInsert(base).withValue("name", "ada").build());
        ops.add(ContentProviderOperation.newInsert(base).withValueBackReference("parent", 0)
                .build());
        ops.add(ContentProviderOperation.newUpdate(base).withValue("x", 1).build());
        ContentProviderResult[] results = rows.applyBatch(ops);
        check("content://t/rows/41".equals(results[0].uri.toString())
                && rows.inserted.get(1).getAsLong("parent") == 41 && results[2].count == 3,
                "batch " + java.util.Arrays.toString(results));
        p = Parcel.obtain();
        ops.get(1).writeToParcel(p, 0);
        results[0].writeToParcel(p, 0);
        p.setDataPosition(0);
        check(ContentProviderOperation.CREATOR.createFromParcel(p).isInsert()
                && ContentProviderResult.CREATOR.createFromParcel(p).uri.equals(results[0].uri),
                "operation parcels");

        int[] got = new int[1];
        ResultReceiver receiver = new ResultReceiver(null) {
            @Override
            protected void onReceiveResult(int code, Bundle data) {
                got[0] = code;
            }
        };
        p = Parcel.obtain();
        receiver.writeToParcel(p, 0);
        p.setDataPosition(0);
        ResultReceiver.CREATOR.createFromParcel(p).send(7, null);
        check(got[0] == 7, "result receiver through a parcel");

        UUID id = UUID.randomUUID();
        check(new ParcelUuid(id).getUuid().equals(id)
                && ParcelUuid.fromString(id.toString()).equals(new ParcelUuid(id)), "parcel uuid");
        check("x".equals(new LocusId("x").getId()) && new LocusId("x").equals(new LocusId("x")),
                "locus id");

        PictureInPictureParams pip = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9)).setAutoEnterEnabled(true).build();
        check(pip.getAspectRatio().equals(new Rational(16, 9)) && pip.isAutoEnterEnabled(), "pip");

        Notification.ProgressStyle progress = new Notification.ProgressStyle()
                .addProgressSegment(new Notification.ProgressStyle.Segment(30))
                .addProgressSegment(new Notification.ProgressStyle.Segment(20)).setProgress(10);
        check(progress.getProgressMax() == 50 && new Notification.ProgressStyle().getProgressMax() == 100,
                "progress max");

        RemoteInput input = new RemoteInput.Builder("reply").setAllowDataType("image/png", true)
                .build();
        Intent intent = new Intent();
        RemoteInput.addDataResultToIntent(input, intent,
                Map.of("image/png", Uri.parse("content://x/1")));
        Map<String, Uri> data = RemoteInput.getDataResultsFromIntent(intent, "reply");
        check(data.size() == 1 && "content://x/1".equals(data.get("image/png").toString())
                && RemoteInput.getDataResultsFromIntent(intent, "other") == null, "data results");
        android.app.assist.AssistContent assist = new android.app.assist.AssistContent();
        assist.setWebUri(Uri.parse("https://x.org/a"));
        assist.getExtras().putInt("n", 1);
        Parcel ap = Parcel.obtain();
        assist.writeToParcel(ap, 0);
        ap.setDataPosition(0);
        android.app.assist.AssistContent assistBack =
                android.app.assist.AssistContent.CREATOR.createFromParcel(ap);
        check(assist.isAppProvidedWebUri() && "https://x.org/a".equals(assistBack.getWebUri().toString())
                && assistBack.getExtras().getInt("n") == 1, "assist content");

        android.service.chooser.ChooserTarget target = new android.service.chooser.ChooserTarget(
                "Ada", null, 0.5f, new android.content.ComponentName("p", "p.A"), null);
        check(target.getScore() == 0.5f && "Ada".equals(target.getTitle().toString()),
                "chooser target");

        // NOAA WMM2020 calculator, 2020-01-01: London 0.18 deg E, San Francisco 13.1 deg E.
        long jan2020 = 1577836800000L;
        float london = new android.hardware.GeomagneticField(51.5f, -0.13f, 0, jan2020)
                .getDeclination();
        float sf = new android.hardware.GeomagneticField(37.77f, -122.42f, 0, jan2020)
                .getDeclination();
        check(Math.abs(london - 0.2f) < 0.6f && Math.abs(sf - 13.1f) < 0.6f,
                "declination " + london + "," + sf);

        android.security.KeyPairGeneratorSpec.Builder spec =
                new android.security.KeyPairGeneratorSpec.Builder(new android.content.ContextWrapper(null))
                        .setAlias("k").setSubject(new javax.security.auth.x500.X500Principal("CN=k"))
                        .setSerialNumber(java.math.BigInteger.ONE)
                        .setStartDate(new java.util.Date(0)).setEndDate(new java.util.Date(1000));
        String badType;
        try {
            spec.setKeyType("DSA");
            badType = "none";
        } catch (java.security.NoSuchAlgorithmException e) {
            badType = "NoSuchAlgorithm";
        }
        String noDates;
        try {
            new android.security.KeyPairGeneratorSpec.Builder(new android.content.ContextWrapper(null))
                    .setAlias("k").build();
            noDates = "none";
        } catch (IllegalArgumentException e) {
            noDates = "IllegalArgument";
        }
        check(spec.build().getKeySize() == -1 && spec.build().getKeyType() == null
                && badType.equals("NoSuchAlgorithm") && noDates.equals("IllegalArgument"),
                "legacy key spec " + badType + "," + noDates);
        System.out.println("ok: OsContentTest");
    }
}
