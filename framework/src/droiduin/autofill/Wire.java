package droiduin.autofill;

import android.graphics.Rect;
import android.os.Parcel;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;

import java.util.ArrayList;
import java.util.List;

/**
 * The calls between an app's {@link ClientSession} and the autofill service's
 * {@link AutofillHost}, AOSP's {@code IAutoFillManager} and {@code IAutoFillManagerClient}
 * between an app and system_server, here between the app and the service's process through
 * droiduin-system (Binder across apps): the broker stamps each call with the caller's uid,
 * which each side checks.
 *
 * <p>App to host ({@link AutofillHost}): {@link #START} (the client's binder, the session id,
 * the focused id and its bounds, the request flags, the structure), {@link #VIEW_ENTERED}
 * (replied {@link #NEEDS_REQUEST} when no response covers the id: the client then sends a
 * {@link #FILL_REQUEST} with a new structure, AOSP's new partition), {@link #VIEW_EXITED},
 * {@link #VALUE_CHANGED} (only the field whose dataset picker shows, for its filter),
 * {@link #FINISH} (commit or cancel; a commit carries the current values of the ids the host
 * tracks for saving).
 *
 * <p>Host to app (the client's binder): {@link #AUTOFILL} (the picked dataset's ids and
 * values), {@link #UI_SHOWN}/{@link #UI_HIDDEN} (the picker of a field), {@link #TRACK}
 * (the ids to send values of at commit, whether the session saves once they are all
 * invisible, the save trigger id, whether finishing the activity saves) and
 * {@link #FINISHED} (the host ended the session), {@link #NEEDS_REQUEST} (no response covers
 * the field entered: the app sends a {@link #FILL_REQUEST}). All calls are one-way.
 */
final class Wire {
    private Wire() {}

    static final String SERVICE_INTERFACE = "android.service.autofill.AutofillService";

    // app -> host
    static final int START = 1;
    static final int VIEW_ENTERED = 2;
    static final int FILL_REQUEST = 3;
    static final int VIEW_EXITED = 4;
    static final int VALUE_CHANGED = 5;
    static final int FINISH = 6;

    // host -> app
    static final int AUTOFILL = 1;
    static final int UI_SHOWN = 2;
    static final int UI_HIDDEN = 3;
    static final int TRACK = 4;
    static final int FINISHED = 5;
    static final int NEEDS_REQUEST = 6;

    static void writeIds(Parcel p, List<AutofillId> ids) {
        p.writeInt(ids.size());
        for (AutofillId id : ids) {
            id.writeToParcel(p, 0);
        }
    }

    static ArrayList<AutofillId> readIds(Parcel p) {
        int n = p.readInt();
        ArrayList<AutofillId> ids = new ArrayList<>(Math.max(n, 0));
        for (int i = 0; i < n; i++) {
            ids.add(AutofillId.CREATOR.createFromParcel(p));
        }
        return ids;
    }

    static void writeValues(Parcel p, List<AutofillValue> values) {
        p.writeInt(values.size());
        for (AutofillValue v : values) {
            p.writeTypedObject(v, 0);
        }
    }

    static ArrayList<AutofillValue> readValues(Parcel p) {
        int n = p.readInt();
        ArrayList<AutofillValue> values = new ArrayList<>(Math.max(n, 0));
        for (int i = 0; i < n; i++) {
            values.add(p.readTypedObject(AutofillValue.CREATOR));
        }
        return values;
    }

    static void writeRect(Parcel p, Rect r) {
        p.writeBoolean(r != null);
        if (r != null) {
            p.writeInt(r.left);
            p.writeInt(r.top);
            p.writeInt(r.right);
            p.writeInt(r.bottom);
        }
    }

    static Rect readRect(Parcel p) {
        return p.readBoolean() ? new Rect(p.readInt(), p.readInt(), p.readInt(), p.readInt())
                : null;
    }
}
