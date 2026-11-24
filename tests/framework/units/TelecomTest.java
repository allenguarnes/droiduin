import android.content.ComponentName;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.UserHandle;
import android.telecom.CallAudioState;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Telecom without a Telecom service, as on AOSP when ITelecomService is absent: registering and
 * placing calls do nothing, queries answer null or false; a Connection keeps its own state and
 * calls onStateChanged; the value classes round-trip through a parcel.
 */
public class TelecomTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static <T> T roundTrip(android.os.Parcelable v, android.os.Parcelable.Creator<T> creator) {
        Parcel p = Parcel.obtain();
        v.writeToParcel(p, 0);
        p.setDataPosition(0);
        T back = creator.createFromParcel(p);
        p.recycle();
        return back;
    }

    public static void main(String[] args) {
        PhoneAccountHandle handle = new PhoneAccountHandle(
                new ComponentName("com.example", "com.example.Calls"), "acct");
        check(handle.getUserHandle().equals(UserHandle.of(0))
                && roundTrip(handle, PhoneAccountHandle.CREATOR).equals(handle), "handle");

        PhoneAccount account = PhoneAccount.builder(handle, "Calls")
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
                .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
                .build();
        check(account.getSupportedUriSchemes().equals(List.of("sip"))
                && account.supportsUriScheme("sip") && !account.supportsUriScheme("tel")
                && account.hasCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                && !account.hasSimultaneousCallingRestriction(), "account " + account);
        check(new PhoneAccount.Builder(handle, "x").build().getSupportedUriSchemes()
                .equals(List.of("tel")), "tel is the default scheme");
        check(roundTrip(account, PhoneAccount.CREATOR).equals(account)
                && account.toBuilder().build().equals(account), "account parcel");

        TelecomManager tm = TelecomManager.get();
        tm.registerPhoneAccount(account);
        Bundle extras = new Bundle();
        tm.addNewIncomingCall(handle, extras);
        tm.placeCall(Uri.parse("tel:123"), extras);
        String transactional;
        try {
            tm.getRegisteredPhoneAccounts();
            transactional = "none";
        } catch (IllegalStateException e) {
            transactional = "IllegalState";
        }
        check(tm.getPhoneAccount(handle) == null && !tm.isIncomingCallPermitted(handle)
                && !tm.endCall() && tm.getLine1Number(handle) == null
                && tm.getCallCapablePhoneAccountsAcrossProfiles().isEmpty()
                && "content://icc/adn".equals(tm.getAdnUriForPhoneAccount(handle).toString())
                && transactional.equals("IllegalState"), "no telecom service");

        List<Integer> states = new ArrayList<>();
        Connection c = new Connection() {
            @Override
            public void onStateChanged(int state) {
                states.add(state);
            }
        };
        c.setAddress(Uri.parse("tel:5"), TelecomManager.PRESENTATION_ALLOWED);
        c.setRingbackRequested(true);
        c.setDialing();
        c.setActive();
        c.setActive();
        c.putExtras(extras);
        Bundle more = new Bundle();
        more.putString("k", "v");
        c.setExtras(more);
        c.setExtras(new Bundle());
        DisconnectCause local = new DisconnectCause(DisconnectCause.LOCAL, "hangup");
        c.setDisconnected(local);
        c.setRinging();
        check(states.equals(List.of(Connection.STATE_DIALING, Connection.STATE_ACTIVE,
                        Connection.STATE_DISCONNECTED))
                && c.getState() == Connection.STATE_DISCONNECTED && !c.isRingbackRequested()
                && c.getDisconnectCause() == local && "tel:5".equals(c.getAddress().toString())
                && c.getExtras().isEmpty() && c.getCallAudioState() == null,
                "connection " + states);
        Connection failed = Connection.createFailedConnection(local);
        String immutable;
        try {
            failed.setActive();
            immutable = "none";
        } catch (UnsupportedOperationException e) {
            immutable = "Unsupported";
        }
        check(failed.getState() == Connection.STATE_DISCONNECTED && immutable.equals("Unsupported")
                && Connection.createCanceledConnection().getDisconnectCause().getCode()
                        == DisconnectCause.CANCELED
                && "ACTIVE".equals(Connection.stateToString(Connection.STATE_ACTIVE)),
                "failed connection");

        DisconnectCause cause = new DisconnectCause(DisconnectCause.ERROR, "Label", "Desc", "why");
        check(roundTrip(cause, DisconnectCause.CREATOR).equals(cause) && cause.getTone() == -1,
                "cause " + cause);
        CallAudioState audio = new CallAudioState(true, CallAudioState.ROUTE_SPEAKER,
                CallAudioState.ROUTE_SPEAKER | CallAudioState.ROUTE_EARPIECE);
        check(roundTrip(audio, CallAudioState.CREATOR).equals(audio)
                && "EARPIECE, SPEAKER".equals(CallAudioState.audioRouteToString(
                        audio.getSupportedRouteMask())), "audio " + audio);
        ConnectionRequest request = new ConnectionRequest(handle, Uri.parse("tel:9"), extras);
        ConnectionRequest back = roundTrip(request, ConnectionRequest.CREATOR);
        check(back.getAccountHandle().equals(handle) && back.getVideoState() == 0
                && "tel:9".equals(back.getAddress().toString()), "request");
        System.out.println("ok TelecomTest");
    }
}
