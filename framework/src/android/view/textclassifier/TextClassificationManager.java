package android.view.textclassifier;

/**
 * Text classification service. There is no system classifier here (no TextClassifierService,
 * no models), so {@link #getTextClassifier()} gives {@link TextClassifier#NO_OP}, as on a device
 * without one, unless the app set its own; sessions wrap that classifier.
 */
public final class TextClassificationManager {
    private TextClassifier mCustomTextClassifier;
    private TextClassificationSessionFactory mSessionFactory;

    TextClassificationManager() {
    }

    /** For {@code getSystemService(TEXT_CLASSIFICATION_SERVICE)}; one per context. */
    @droiduin.Internal
    public static TextClassificationManager create(android.content.Context context) {
        return new TextClassificationManager();
    }

    public android.view.textclassifier.TextClassifier createTextClassificationSession(android.view.textclassifier.TextClassificationContext p0) {
        java.util.Objects.requireNonNull(p0);
        TextClassificationSessionFactory factory;
        synchronized (this) {
            factory = mSessionFactory;
        }
        if (factory != null) {
            TextClassifier session = factory.createTextClassificationSession(p0);
            java.util.Objects.requireNonNull(session, "Session Factory should never return null");
            return session;
        }
        return new Session(getTextClassifier());
    }
    public android.view.textclassifier.TextClassifier getTextClassifier() {
        synchronized (this) {
            return mCustomTextClassifier != null ? mCustomTextClassifier : TextClassifier.NO_OP;
        }
    }
    public void setTextClassificationSessionFactory(android.view.textclassifier.TextClassificationSessionFactory p0) {
        synchronized (this) {
            mSessionFactory = p0;
        }
    }
    public void setTextClassifier(android.view.textclassifier.TextClassifier p0) {
        synchronized (this) {
            mCustomTextClassifier = p0;
        }
    }

    /** A session over a classifier: it delegates until destroyed, then refuses calls. */
    private static final class Session implements TextClassifier {
        private final TextClassifier mDelegate;
        private volatile boolean mDestroyed;

        Session(TextClassifier delegate) {
            mDelegate = delegate;
        }

        private void checkDestroyed() {
            if (mDestroyed) {
                throw new IllegalStateException("This TextClassification session has been destroyed");
            }
        }

        @Override
        public TextSelection suggestSelection(TextSelection.Request request) {
            checkDestroyed();
            return mDelegate.suggestSelection(request);
        }

        @Override
        public TextClassification classifyText(TextClassification.Request request) {
            checkDestroyed();
            return mDelegate.classifyText(request);
        }

        @Override
        public TextLinks generateLinks(TextLinks.Request request) {
            checkDestroyed();
            return mDelegate.generateLinks(request);
        }

        @Override
        public TextLanguage detectLanguage(TextLanguage.Request request) {
            checkDestroyed();
            return mDelegate.detectLanguage(request);
        }

        @Override
        public ConversationActions suggestConversationActions(ConversationActions.Request request) {
            checkDestroyed();
            return mDelegate.suggestConversationActions(request);
        }

        @Override
        public void onSelectionEvent(SelectionEvent event) {
            checkDestroyed();
        }

        @Override
        public void onTextClassifierEvent(TextClassifierEvent event) {
            checkDestroyed();
        }

        @Override
        public int getMaxGenerateLinksTextLength() {
            return mDelegate.getMaxGenerateLinksTextLength();
        }

        @Override
        public void destroy() {
            mDestroyed = true;
        }

        @Override
        public boolean isDestroyed() {
            return mDestroyed;
        }
    }
}
