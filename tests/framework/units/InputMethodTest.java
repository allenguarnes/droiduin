import android.content.ClipDescription;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.graphics.RectF;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PersistableBundle;
import android.text.InputType;
import android.view.inputmethod.CompletionInfo;
import android.view.inputmethod.ConnectionlessHandwritingCallback;
import android.view.inputmethod.CorrectionInfo;
import android.view.inputmethod.CursorAnchorInfo;
import android.view.inputmethod.DeleteGesture;
import android.view.inputmethod.DeleteRangeGesture;
import android.view.inputmethod.EditorBoundsInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.HandwritingGesture;
import android.view.inputmethod.InputContentInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.view.inputmethod.InsertGesture;
import android.view.inputmethod.InsertModeGesture;
import android.view.inputmethod.JoinOrSplitGesture;
import android.view.inputmethod.RemoveSpaceGesture;
import android.view.inputmethod.SelectGesture;
import android.view.inputmethod.SelectRangeGesture;
import android.view.inputmethod.SurroundingText;
import android.view.inputmethod.TextAttribute;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** android.view.inputmethod value classes through Parcel, and the no-handwriting answers. */
public class InputMethodTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static <T extends Parcelable> T roundTrip(T value, Parcelable.Creator<T> creator) {
        Parcel p = Parcel.obtain();
        value.writeToParcel(p, 0);
        p.setDataPosition(0);
        T back = creator.createFromParcel(p);
        check(p.dataAvail() == 0, value.getClass().getSimpleName() + " read all it wrote");
        p.recycle();
        return back;
    }

    static void gestures() {
        RectF area = new RectF(1, 2, 30, 40);
        RectF end = new RectF(50, 2, 60, 40);
        SelectGesture select = new SelectGesture.Builder().setSelectionArea(area)
                .setGranularity(HandwritingGesture.GRANULARITY_WORD).setFallbackText("fb").build();
        SelectGesture selectBack = roundTrip(select, SelectGesture.CREATOR);
        check(selectBack.equals(select) && selectBack.getSelectionArea().equals(area)
                && selectBack.getGranularity() == HandwritingGesture.GRANULARITY_WORD
                && "fb".equals(selectBack.getFallbackText()), "SelectGesture");
        check(roundTrip(new SelectRangeGesture.Builder().setSelectionStartArea(area)
                .setSelectionEndArea(end).setGranularity(HandwritingGesture.GRANULARITY_CHARACTER)
                .build(), SelectRangeGesture.CREATOR).getSelectionEndArea().equals(end),
                "SelectRangeGesture");
        DeleteGesture delete = new DeleteGesture.Builder().setDeletionArea(area)
                .setGranularity(HandwritingGesture.GRANULARITY_CHARACTER).build();
        check(roundTrip(delete, DeleteGesture.CREATOR).equals(delete), "DeleteGesture");
        DeleteRangeGesture deleteRange = new DeleteRangeGesture.Builder()
                .setDeletionStartArea(area).setDeletionEndArea(end)
                .setGranularity(HandwritingGesture.GRANULARITY_WORD).build();
        check(roundTrip(deleteRange, DeleteRangeGesture.CREATOR).getDeletionStartArea()
                .equals(area), "DeleteRangeGesture");
        InsertGesture insert = new InsertGesture.Builder().setInsertionPoint(new PointF(3, 4))
                .setTextToInsert("hi").build();
        InsertGesture insertBack = roundTrip(insert, InsertGesture.CREATOR);
        check(insertBack.getTextToInsert().equals("hi")
                && insertBack.getInsertionPoint().equals(3, 4), "InsertGesture");
        CancellationSignal signal = new CancellationSignal();
        InsertModeGesture mode = new InsertModeGesture.Builder()
                .setInsertionPoint(new PointF(5, 6)).setCancellationSignal(signal).build();
        check(roundTrip(mode, InsertModeGesture.CREATOR).getCancellationSignal() == signal,
                "InsertModeGesture keeps its signal");
        check(roundTrip(new JoinOrSplitGesture.Builder().setJoinOrSplitPoint(new PointF(7, 8))
                .build(), JoinOrSplitGesture.CREATOR).getJoinOrSplitPoint().equals(7, 8),
                "JoinOrSplitGesture");
        RemoveSpaceGesture remove = new RemoveSpaceGesture.Builder()
                .setPoints(new PointF(1, 1), new PointF(9, 1)).build();
        check(roundTrip(remove, RemoveSpaceGesture.CREATOR).getEndPoint().equals(9, 1),
                "RemoveSpaceGesture");
        boolean threw = false;
        try {
            new SelectGesture.Builder().setSelectionArea(area).build();
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "a gesture without granularity is refused");
    }

    static void valueClasses() {
        PersistableBundle extras = new PersistableBundle();
        extras.putString("k", "v");
        TextAttribute attr = new TextAttribute.Builder()
                .setTextConversionSuggestions(List.of("a", "b")).setExtras(extras).build();
        TextAttribute attrBack = roundTrip(attr, TextAttribute.CREATOR);
        check(attrBack.getTextConversionSuggestions().equals(List.of("a", "b"))
                && "v".equals(attrBack.getExtras().getString("k")), "TextAttribute");

        CompletionInfo completion = roundTrip(new CompletionInfo(9, 2, "text", "label"),
                CompletionInfo.CREATOR);
        check(completion.getId() == 9 && completion.getPosition() == 2
                && completion.getText().toString().equals("text")
                && completion.getLabel().toString().equals("label"), "CompletionInfo");
        CorrectionInfo correction = roundTrip(new CorrectionInfo(4, "teh", "the"),
                CorrectionInfo.CREATOR);
        check(correction.getOffset() == 4 && correction.getNewText().toString().equals("the"),
                "CorrectionInfo");

        InputMethodSubtype subtype = new InputMethodSubtype.InputMethodSubtypeBuilder()
                .setSubtypeLocale("en_US").setLanguageTag("en-US").setSubtypeMode("keyboard")
                .setSubtypeExtraValue("a=1,b").setIsAsciiCapable(true).build();
        InputMethodSubtype subtypeBack = roundTrip(subtype, InputMethodSubtype.CREATOR);
        check(subtypeBack.equals(subtype) && subtypeBack.getLocale().equals("en_US")
                && subtypeBack.getLanguageTag().equals("en-US")
                && subtypeBack.getMode().equals("keyboard") && subtypeBack.isAsciiCapable()
                && "1".equals(subtypeBack.getExtraValueOf("a"))
                && subtypeBack.containsExtraValueKey("b"), "InputMethodSubtype");
        Locale saved = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            check(subtype.getDisplayName(null, "pkg", null).toString()
                    .equals("English (United States)"), "subtype display name");
        } finally {
            Locale.setDefault(saved);
        }

        ExtractedText text = new ExtractedText();
        text.text = "hello";
        text.selectionStart = 1;
        text.selectionEnd = 3;
        text.flags = ExtractedText.FLAG_SINGLE_LINE;
        ExtractedText textBack = roundTrip(text, ExtractedText.CREATOR);
        check(textBack.text.toString().equals("hello") && textBack.selectionEnd == 3
                && textBack.flags == ExtractedText.FLAG_SINGLE_LINE && textBack.hint == null,
                "ExtractedText");
        ExtractedTextRequest request = new ExtractedTextRequest();
        request.token = 5;
        request.hintMaxChars = 100;
        check(roundTrip(request, ExtractedTextRequest.CREATOR).hintMaxChars == 100,
                "ExtractedTextRequest");
        SurroundingText around = roundTrip(new SurroundingText("abc", 1, 2, 10),
                SurroundingText.CREATOR);
        check(around.getText().toString().equals("abc") && around.getOffset() == 10,
                "SurroundingText");
        InputContentInfo content = roundTrip(new InputContentInfo(Uri.parse("content://a/b"),
                new ClipDescription("gif", new String[] {"image/gif"}),
                Uri.parse("https://example.com")), InputContentInfo.CREATOR);
        check(content.getContentUri().toString().equals("content://a/b")
                && content.getDescription().getMimeType(0).equals("image/gif")
                && content.getLinkUri().toString().equals("https://example.com"),
                "InputContentInfo");
    }

    static void editorInfo() {
        EditorInfo info = new EditorInfo();
        info.inputType = InputType.TYPE_CLASS_TEXT;
        info.imeOptions = EditorInfo.IME_ACTION_SEND;
        info.hintText = "hint";
        info.packageName = "pkg";
        info.initialSelStart = 2;
        info.initialSelEnd = 2;
        info.contentMimeTypes = new String[] {"image/*"};
        info.setInitialSurroundingText("abcd");
        info.setStylusHandwritingEnabled(true);
        info.setSupportedHandwritingGestures(List.of(DeleteGesture.class, SelectGesture.class));
        info.setSupportedHandwritingGesturePreviews(Set.of(SelectGesture.class));
        EditorInfo back = roundTrip(info, EditorInfo.CREATOR);
        check(back.inputType == InputType.TYPE_CLASS_TEXT
                && back.imeOptions == EditorInfo.IME_ACTION_SEND
                && back.hintText.toString().equals("hint") && back.packageName.equals("pkg")
                && back.contentMimeTypes[0].equals("image/*") && back.isStylusHandwritingEnabled(),
                "EditorInfo fields");
        check(back.getInitialTextBeforeCursor(10, 0).toString().equals("ab"),
                "EditorInfo surrounding text");
        check(back.getSupportedHandwritingGestures()
                .equals(List.of(SelectGesture.class, DeleteGesture.class)), "gestures in order");
        check(back.getSupportedHandwritingGesturePreviews().equals(Set.of(SelectGesture.class)),
                "gesture previews");
        boolean threw = false;
        try {
            info.setSupportedHandwritingGesturePreviews(Set.of());
            info.setSupportedHandwritingGestures(List.of(HandwritingGesture.class));
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "unknown gesture class refused");
    }

    static void cursorAnchorInfo() {
        Matrix m = new Matrix();
        m.setTranslate(10, 20);
        CursorAnchorInfo info = new CursorAnchorInfo.Builder().setSelectionRange(1, 2)
                .setComposingText(1, "ab").setInsertionMarkerLocation(5, 6, 7, 8,
                        CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION)
                .addCharacterBounds(1, 0, 0, 4, 9, CursorAnchorInfo.FLAG_IS_RTL)
                .addVisibleLineBounds(0, 0, 100, 10).setMatrix(m)
                .setEditorBoundsInfo(new EditorBoundsInfo.Builder()
                        .setEditorBounds(new RectF(0, 0, 200, 50)).build())
                .build();
        CursorAnchorInfo back = roundTrip(info, CursorAnchorInfo.CREATOR);
        check(back.getSelectionEnd() == 2 && back.getComposingText().toString().equals("ab")
                && back.getInsertionMarkerBaseline() == 7
                && back.getCharacterBounds(1).equals(new RectF(0, 0, 4, 9))
                && back.getCharacterBoundsFlags(1) == CursorAnchorInfo.FLAG_IS_RTL
                && back.getVisibleLineBounds().size() == 1 && back.getMatrix().equals(m)
                && back.getEditorBoundsInfo().getEditorBounds().equals(new RectF(0, 0, 200, 50))
                && back.getEditorBoundsInfo().getHandwritingBounds() == null,
                "CursorAnchorInfo: " + back);
    }

    static void noHandwriting() {
        InputMethodManager imm = InputMethodManager.get();
        check(!imm.isStylusHandwritingAvailable(), "no stylus handwriting");
        android.view.View view = new android.view.View(null);
        Boolean[] accepted = new Boolean[1];
        imm.acceptStylusHandwritingDelegation(view, "pkg", Runnable::run, b -> accepted[0] = b);
        check(Boolean.FALSE.equals(accepted[0]), "delegation reports false");
        AtomicInteger error = new AtomicInteger(-1);
        imm.startConnectionlessStylusHandwriting(view, null, Runnable::run,
                new ConnectionlessHandwritingCallback() {
                    @Override
                    public void onResult(CharSequence text) {
                        error.set(-2);
                    }

                    @Override
                    public void onError(int code) {
                        error.set(code);
                    }
                });
        check(error.get()
                == ConnectionlessHandwritingCallback.CONNECTIONLESS_HANDWRITING_ERROR_UNSUPPORTED,
                "connectionless handwriting is unsupported");
        check(!imm.setCurrentInputMethodSubtype(new InputMethodSubtype.InputMethodSubtypeBuilder()
                .build()), "subtype switch refused");
    }

    public static void main(String[] args) {
        gestures();
        valueClasses();
        editorInfo();
        cursorAnchorInfo();
        noHandwriting();
        System.out.println("ok InputMethodTest");
    }
}
