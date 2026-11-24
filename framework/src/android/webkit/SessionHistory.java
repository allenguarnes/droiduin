package android.webkit;

/**
 * A snapshot of a WebView's session history ({@link WebView#copyBackForwardList}), as the
 * helper last reported it. Favicons are not kept (null, as before a page's icon arrives).
 */
final class SessionHistory extends WebBackForwardList {
    private static final long serialVersionUID = 1L;

    private final Item[] mItems;
    private final int mCurrent;

    SessionHistory(int current, String[] urls, String[] originals, String[] titles) {
        int n = Math.min(urls.length, Math.min(originals.length, titles.length));
        mItems = new Item[n];
        for (int i = 0; i < n; i++) {
            mItems[i] = new Item(urls[i], originals[i], titles[i]);
        }
        mCurrent = n == 0 ? -1 : Math.max(0, Math.min(current, n - 1));
    }

    private SessionHistory(Item[] items, int current) {
        mItems = items;
        mCurrent = current;
    }

    static final SessionHistory EMPTY = new SessionHistory(new Item[0], -1);

    @Override
    protected synchronized SessionHistory clone() {
        return new SessionHistory(mItems.clone(), mCurrent);
    }

    @Override
    public synchronized int getCurrentIndex() {
        return mCurrent;
    }

    @Override
    public synchronized WebHistoryItem getCurrentItem() {
        return mCurrent >= 0 ? mItems[mCurrent] : null;
    }

    @Override
    public synchronized WebHistoryItem getItemAtIndex(int index) {
        return index >= 0 && index < mItems.length ? mItems[index] : null;
    }

    @Override
    public synchronized int getSize() {
        return mItems.length;
    }

    private static final class Item extends WebHistoryItem {
        private final String mUrl;
        private final String mOriginalUrl;
        private final String mTitle;

        Item(String url, String originalUrl, String title) {
            mUrl = url;
            mOriginalUrl = originalUrl;
            mTitle = title;
        }

        @Override
        protected Item clone() {
            return new Item(mUrl, mOriginalUrl, mTitle);
        }

        @Override
        public android.graphics.Bitmap getFavicon() {
            return null;
        }

        @Override
        public String getOriginalUrl() {
            return mOriginalUrl;
        }

        @Override
        public String getTitle() {
            return mTitle;
        }

        @Override
        public String getUrl() {
            return mUrl;
        }
    }
}
