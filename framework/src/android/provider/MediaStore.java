package android.provider;

/**
 * Media provider contract: constants and URI helpers. The {@code media} authority is answered by
 * {@code droiduin.app.MediaProvider}, an index of the shared storage the app sees. The static
 * helpers (opening media files, the deprecated thumbnail and bitmap loaders, insertImage) work
 * through the content resolver as AOSP's. The version, generation and the write, trash,
 * delete and favorite requests come from the provider through {@code call}: a request is
 * carried out only for the app's own items, else its intent comes back cancelled.
 */
public final class MediaStore {
    /** {@code call} on the media provider (see droiduin.app.MediaProvider). */
    private static android.os.Bundle call(android.content.ContentResolver resolver,
            String method, String arg, android.os.Bundle extras) {
        android.os.Bundle out = resolver.call(AUTHORITY, method, arg, extras);
        return out != null ? out : android.os.Bundle.EMPTY;
    }

    private static android.app.PendingIntent request(android.content.ContentResolver resolver,
            String kind, java.util.Collection<android.net.Uri> uris, boolean value) {
        java.util.Objects.requireNonNull(resolver, "resolver");
        java.util.Objects.requireNonNull(uris, "uris");
        android.os.Bundle extras = new android.os.Bundle();
        extras.putParcelableArrayList("uris", new java.util.ArrayList<>(uris));
        extras.putBoolean("value", value);
        return call(resolver, "droiduin:request", kind, extras)
                .getParcelable("value", android.app.PendingIntent.class);
    }

    /** {@code content://media/<volume>/<path...>}, as AOSP builds every collection URI. */
    static android.net.Uri content(String volume, String... path) {
        android.net.Uri.Builder b = AUTHORITY_URI.buildUpon().appendPath(volume);
        for (String p : path) {
            b.appendPath(p);
        }
        return b.build();
    }

    /** {@code <collection>/<id>/<child>}, the nested member collections. */
    static android.net.Uri member(android.net.Uri collection, long id, String child) {
        return android.content.ContentUris.withAppendedId(collection, id).buildUpon()
                .appendPath(child).build();
    }

    public static final String ACCESS_MEDIA_OWNER_PACKAGE_NAME_PERMISSION = "com.android.providers.media.permission.ACCESS_MEDIA_OWNER_PACKAGE_NAME";
    public static final String ACCESS_OEM_METADATA_PERMISSION = "com.android.providers.media.permission.ACCESS_OEM_METADATA";
    public static final String ACTION_IMAGE_CAPTURE = "android.media.action.IMAGE_CAPTURE";
    public static final String ACTION_IMAGE_CAPTURE_SECURE = "android.media.action.IMAGE_CAPTURE_SECURE";
    public static final String ACTION_MOTION_PHOTO_CAPTURE = "android.provider.action.MOTION_PHOTO_CAPTURE";
    public static final String ACTION_MOTION_PHOTO_CAPTURE_SECURE = "android.provider.action.MOTION_PHOTO_CAPTURE_SECURE";
    public static final String ACTION_PICK_IMAGES = "android.provider.action.PICK_IMAGES";
    public static final String ACTION_PICK_IMAGES_SETTINGS = "android.provider.action.PICK_IMAGES_SETTINGS";
    public static final String ACTION_REVIEW = "android.provider.action.REVIEW";
    public static final String ACTION_REVIEW_SECURE = "android.provider.action.REVIEW_SECURE";
    public static final String ACTION_VIDEO_CAPTURE = "android.media.action.VIDEO_CAPTURE";
    public static final String AUTHORITY = "media";
    public static final android.net.Uri AUTHORITY_URI = android.net.Uri.parse("content://media");
    public static final String EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT = "android.provider.extra.ACCEPT_ORIGINAL_MEDIA_FORMAT";
    public static final String EXTRA_BRIGHTNESS = "android.provider.extra.BRIGHTNESS";
    public static final String EXTRA_DURATION_LIMIT = "android.intent.extra.durationLimit";
    public static final String EXTRA_FINISH_ON_COMPLETION = "android.intent.extra.finishOnCompletion";
    public static final String EXTRA_FULL_SCREEN = "android.intent.extra.fullScreen";
    public static final String EXTRA_MEDIA_ALBUM = "android.intent.extra.album";
    public static final String EXTRA_MEDIA_ARTIST = "android.intent.extra.artist";
    public static final String EXTRA_MEDIA_CAPABILITIES = "android.provider.extra.MEDIA_CAPABILITIES";
    public static final String EXTRA_MEDIA_CAPABILITIES_UID = "android.provider.extra.MEDIA_CAPABILITIES_UID";
    public static final String EXTRA_MEDIA_FOCUS = "android.intent.extra.focus";
    public static final String EXTRA_MEDIA_GENRE = "android.intent.extra.genre";
    @Deprecated public static final String EXTRA_MEDIA_PLAYLIST = "android.intent.extra.playlist";
    public static final String EXTRA_MEDIA_RADIO_CHANNEL = "android.intent.extra.radio_channel";
    public static final String EXTRA_MEDIA_TITLE = "android.intent.extra.title";
    public static final String EXTRA_OUTPUT = "output";
    public static final String EXTRA_PICKER_PRE_SELECTION_URIS = "android.provider.extra.PICKER_PRE_SELECTION_URIS";
    public static final String EXTRA_PICK_IMAGES_ACCENT_COLOR = "android.provider.extra.PICK_IMAGES_ACCENT_COLOR";
    public static final String EXTRA_PICK_IMAGES_IN_ORDER = "android.provider.extra.PICK_IMAGES_IN_ORDER";
    public static final String EXTRA_PICK_IMAGES_LAUNCH_TAB = "android.provider.extra.PICK_IMAGES_LAUNCH_TAB";
    public static final String EXTRA_PICK_IMAGES_MAX = "android.provider.extra.PICK_IMAGES_MAX";
    public static final String EXTRA_SCREEN_ORIENTATION = "android.intent.extra.screenOrientation";
    public static final String EXTRA_SHOW_ACTION_ICONS = "android.intent.extra.showActionIcons";
    public static final String EXTRA_SIZE_LIMIT = "android.intent.extra.sizeLimit";
    public static final String EXTRA_VIDEO_QUALITY = "android.intent.extra.videoQuality";
    public static final String INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH = "android.media.action.MEDIA_PLAY_FROM_SEARCH";
    public static final String INTENT_ACTION_MEDIA_SEARCH = "android.intent.action.MEDIA_SEARCH";
    @Deprecated public static final String INTENT_ACTION_MUSIC_PLAYER = "android.intent.action.MUSIC_PLAYER";
    public static final String INTENT_ACTION_STILL_IMAGE_CAMERA = "android.media.action.STILL_IMAGE_CAMERA";
    public static final String INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE = "android.media.action.STILL_IMAGE_CAMERA_SECURE";
    public static final String INTENT_ACTION_TEXT_OPEN_FROM_SEARCH = "android.media.action.TEXT_OPEN_FROM_SEARCH";
    public static final String INTENT_ACTION_VIDEO_CAMERA = "android.media.action.VIDEO_CAMERA";
    public static final String INTENT_ACTION_VIDEO_PLAY_FROM_SEARCH = "android.media.action.VIDEO_PLAY_FROM_SEARCH";
    public static final int MATCH_DEFAULT = 0;
    public static final int MATCH_EXCLUDE = 2;
    public static final int MATCH_INCLUDE = 1;
    public static final int MATCH_ONLY = 3;
    public static final String MEDIA_IGNORE_FILENAME = ".nomedia";
    public static final String MEDIA_SCANNER_VOLUME = "volume";
    public static final String META_DATA_REVIEW_GALLERY_PREWARM_SERVICE = "android.media.review_gallery_prewarm_service";
    public static final String META_DATA_STILL_IMAGE_CAMERA_PREWARM_SERVICE = "android.media.still_image_camera_preview_service";
    public static final int PICK_IMAGES_TAB_ALBUMS = 0;
    public static final int PICK_IMAGES_TAB_IMAGES = 1;
    public static final String QUERY_ARG_INCLUDE_RECENTLY_UNMOUNTED_VOLUMES = "android:query-arg-recently-unmounted-volumes";
    public static final String QUERY_ARG_LATEST_SELECTION_ONLY = "android:query-arg-latest-selection-only";
    public static final String QUERY_ARG_MATCH_FAVORITE = "android:query-arg-match-favorite";
    public static final String QUERY_ARG_MATCH_PENDING = "android:query-arg-match-pending";
    public static final String QUERY_ARG_MATCH_TRASHED = "android:query-arg-match-trashed";
    public static final String QUERY_ARG_MEDIA_STANDARD_SORT_ORDER = "android:query-arg-media-standard-sort-order";
    public static final String QUERY_ARG_RELATED_URI = "android:query-arg-related-uri";
    public static final String UNKNOWN_STRING = "<unknown>";
    public static final String VOLUME_EXTERNAL = "external";
    public static final String VOLUME_EXTERNAL_PRIMARY = "external_primary";
    public static final String VOLUME_INTERNAL = "internal";
    public MediaStore() {
        throw new droiduin.NotImplemented("android.provider.MediaStore#<init>()");
    }
    public static boolean canManageMedia(android.content.Context p0) {
        return false;
    }
    public static android.app.PendingIntent createDeleteRequest(android.content.ContentResolver p0, java.util.Collection<android.net.Uri> p1) {
        return request(p0, "delete", p1, true);
    }
    public static android.app.PendingIntent createFavoriteRequest(android.content.ContentResolver p0, java.util.Collection<android.net.Uri> p1, boolean p2) {
        return request(p0, "favorite", p1, p2);
    }
    public static android.app.PendingIntent createTrashRequest(android.content.ContentResolver p0, java.util.Collection<android.net.Uri> p1, boolean p2) {
        return request(p0, "trash", p1, p2);
    }
    public static android.app.PendingIntent createWriteRequest(android.content.ContentResolver p0, java.util.Collection<android.net.Uri> p1) {
        return request(p0, "write", p1, true);
    }
    public static android.net.Uri getDocumentUri(android.content.Context p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#getDocumentUri(android.content.Context,android.net.Uri)");
    }
    public static java.util.Set<java.lang.String> getExternalVolumeNames(android.content.Context p0) {
        return java.util.Set.of(VOLUME_EXTERNAL_PRIMARY);
    }
    public static long getGeneration(android.content.Context p0, String p1) {
        return call(p0.getContentResolver(), "droiduin:generation", p1, null).getLong("value");
    }
    public static android.net.Uri getMediaScannerUri() {
        return content("none", "media_scanner");
    }
    public static android.net.Uri getMediaUri(android.content.Context p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#getMediaUri(android.content.Context,android.net.Uri)");
    }
    public static android.os.ParcelFileDescriptor getOriginalMediaFormatFileDescriptor(android.content.Context p0, android.os.ParcelFileDescriptor p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.provider.MediaStore#getOriginalMediaFormatFileDescriptor(android.content.Context,android.os.ParcelFileDescriptor)");
    }
    public static int getPickImagesMaxLimit() {
        return 100;
    }
    public static java.util.Set<java.lang.String> getRecentExternalVolumeNames(android.content.Context p0) {
        return java.util.Set.of(VOLUME_EXTERNAL_PRIMARY);
    }
    public static android.net.Uri getRedactedUri(android.content.ContentResolver p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#getRedactedUri(android.content.ContentResolver,android.net.Uri)");
    }
    public static java.util.List<android.net.Uri> getRedactedUri(android.content.ContentResolver p0, java.util.List<android.net.Uri> p1) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#getRedactedUri(android.content.ContentResolver,java.util.List)");
    }
    public static boolean getRequireOriginal(android.net.Uri p0) {
        return p0.getBooleanQueryParameter("requireOriginal", false);
    }
    public static String getVersion(android.content.Context p0) {
        return call(p0.getContentResolver(), "droiduin:version", null, null).getString("value");
    }
    public static String getVersion(android.content.Context p0, String p1) {
        return getVersion(p0);
    }
    public static String getVolumeName(android.net.Uri p0) {
        java.util.List<String> segments = p0.getPathSegments();
        if (AUTHORITY.equals(p0.getAuthority()) && !segments.isEmpty()) {
            return segments.get(0);
        }
        throw new IllegalArgumentException("Missing volume name: " + p0);
    }
    public static boolean isCurrentCloudMediaProviderAuthority(android.content.ContentResolver p0, String p1) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#isCurrentCloudMediaProviderAuthority(android.content.ContentResolver,java.lang.String)");
    }
    public static boolean isCurrentSystemGallery(android.content.ContentResolver p0, int p1, String p2) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#isCurrentSystemGallery(android.content.ContentResolver,int,java.lang.String)");
    }
    public static boolean isSupportedCloudMediaProviderAuthority(android.content.ContentResolver p0, String p1) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#isSupportedCloudMediaProviderAuthority(android.content.ContentResolver,java.lang.String)");
    }
    public static void markIsFavoriteStatus(android.content.ContentResolver p0, java.util.Collection<android.net.Uri> p1, boolean p2) {
        throw new droiduin.NotImplemented("android.provider.MediaStore#markIsFavoriteStatus(android.content.ContentResolver,java.util.Collection,boolean)");
    }
    public static void notifyCloudMediaChangedEvent(android.content.ContentResolver p0, String p1, String p2) throws java.lang.SecurityException {
        throw new droiduin.NotImplemented("android.provider.MediaStore#notifyCloudMediaChangedEvent(android.content.ContentResolver,java.lang.String,java.lang.String)");
    }
    public static android.content.res.AssetFileDescriptor openAssetFileDescriptor(android.content.ContentResolver p0, android.net.Uri p1, String p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "resolver");
        java.util.Objects.requireNonNull(p1, "uri");
        java.util.Objects.requireNonNull(p2, "mode");
        if (!android.content.ContentResolver.SCHEME_CONTENT.equals(p1.getScheme())
                || !AUTHORITY.equals(p1.getAuthority())) {
            throw new IllegalArgumentException("Given Uri " + p1 + " should be a media URI");
        }
        return p0.openAssetFileDescriptor(p1, p2, p3);
    }
    public static android.os.ParcelFileDescriptor openFileDescriptor(android.content.ContentResolver p0, android.net.Uri p1, String p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "resolver");
        java.util.Objects.requireNonNull(p1, "uri");
        java.util.Objects.requireNonNull(p2, "mode");
        if (!android.content.ContentResolver.SCHEME_CONTENT.equals(p1.getScheme())
                || !AUTHORITY.equals(p1.getAuthority())) {
            throw new IllegalArgumentException("Given Uri " + p1 + " should be a media URI");
        }
        return p0.openFileDescriptor(p1, p2, p3);
    }
    public static android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.content.ContentResolver p0, android.net.Uri p1, String p2, android.os.Bundle p3, android.os.CancellationSignal p4) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "resolver");
        java.util.Objects.requireNonNull(p1, "uri");
        java.util.Objects.requireNonNull(p2, "mimeType");
        if (!android.content.ContentResolver.SCHEME_CONTENT.equals(p1.getScheme())
                || !AUTHORITY.equals(p1.getAuthority())) {
            throw new IllegalArgumentException("Given Uri " + p1 + " should be a media URI");
        }
        return p0.openTypedAssetFileDescriptor(p1, p2, p3, p4);
    }
    @Deprecated public static android.net.Uri setIncludePending(android.net.Uri p0) {
        return p0.buildUpon().appendQueryParameter("includePending", "1").build();
    }
    public static android.net.Uri setRequireOriginal(android.net.Uri p0) {
        return p0.buildUpon().appendQueryParameter("requireOriginal", "1").build();
    }
    public static final class Audio {
        public Audio() {
            throw new droiduin.NotImplemented("android.provider.MediaStore.Audio#<init>()");
        }
        @Deprecated public static String keyFor(String p0) {
            throw new droiduin.NotImplemented("android.provider.MediaStore.Audio#keyFor(java.lang.String)");
        }
        public static interface AlbumColumns {
            public static final String ALBUM = "album";
            @Deprecated public static final String ALBUM_ART = "album_art";
            public static final String ALBUM_ID = "album_id";
            @Deprecated public static final String ALBUM_KEY = "album_key";
            public static final String ARTIST = "artist";
            public static final String ARTIST_ID = "artist_id";
            @Deprecated public static final String ARTIST_KEY = "artist_key";
            public static final String FIRST_YEAR = "minyear";
            public static final String LAST_YEAR = "maxyear";
            public static final String NUMBER_OF_SONGS = "numsongs";
            public static final String NUMBER_OF_SONGS_FOR_ARTIST = "numsongs_by_artist";
        }
        public static final class Albums implements android.provider.BaseColumns, android.provider.MediaStore.Audio.AlbumColumns {
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/albums";
            public static final String DEFAULT_SORT_ORDER = "album_key";
            public static final String ENTRY_CONTENT_TYPE = "vnd.android.cursor.item/album";
            public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            public Albums() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Albums#<init>()");
            }
            public static android.net.Uri getContentUri(String p0) {
                return content(p0, "audio", "albums");
            }
        }
        public static interface ArtistColumns {
            public static final String ARTIST = "artist";
            @Deprecated public static final String ARTIST_KEY = "artist_key";
            public static final String NUMBER_OF_ALBUMS = "number_of_albums";
            public static final String NUMBER_OF_TRACKS = "number_of_tracks";
        }
        public static final class Artists implements android.provider.BaseColumns, android.provider.MediaStore.Audio.ArtistColumns {
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/artists";
            public static final String DEFAULT_SORT_ORDER = "artist_key";
            public static final String ENTRY_CONTENT_TYPE = "vnd.android.cursor.item/artist";
            public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            public Artists() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Artists#<init>()");
            }
            public static android.net.Uri getContentUri(String p0) {
                return content(p0, "audio", "artists");
            }
            public static final class Albums implements android.provider.BaseColumns, android.provider.MediaStore.Audio.AlbumColumns {
                public Albums() {
                    throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Artists.Albums#<init>()");
                }
                public static android.net.Uri getContentUri(String p0, long p1) {
                    return member(Artists.getContentUri(p0), p1, "albums");
                }
            }
        }
        public static interface AudioColumns extends android.provider.MediaStore.MediaColumns {
            public static final String ALBUM_ID = "album_id";
            @Deprecated public static final String ALBUM_KEY = "album_key";
            public static final String ARTIST_ID = "artist_id";
            @Deprecated public static final String ARTIST_KEY = "artist_key";
            public static final String BITS_PER_SAMPLE = "bits_per_sample";
            public static final String BOOKMARK = "bookmark";
            public static final String GENRE = "genre";
            public static final String GENRE_ID = "genre_id";
            @Deprecated public static final String GENRE_KEY = "genre_key";
            public static final String IS_ALARM = "is_alarm";
            public static final String IS_AUDIOBOOK = "is_audiobook";
            public static final String IS_MUSIC = "is_music";
            public static final String IS_NOTIFICATION = "is_notification";
            public static final String IS_PODCAST = "is_podcast";
            public static final String IS_RECORDING = "is_recording";
            public static final String IS_RINGTONE = "is_ringtone";
            public static final String SAMPLERATE = "samplerate";
            @Deprecated public static final String TITLE_KEY = "title_key";
            public static final String TITLE_RESOURCE_URI = "title_resource_uri";
            public static final String TRACK = "track";
            public static final String YEAR = "year";
        }
        public static final class Genres implements android.provider.BaseColumns, android.provider.MediaStore.Audio.GenresColumns {
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/genre";
            public static final String DEFAULT_SORT_ORDER = "name";
            public static final String ENTRY_CONTENT_TYPE = "vnd.android.cursor.item/genre";
            public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            public Genres() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Genres#<init>()");
            }
            public static android.net.Uri getContentUri(String p0) {
                return content(p0, "audio", "genres");
            }
            public static android.net.Uri getContentUriForAudioId(String p0, int p1) {
                return member(Media.getContentUri(p0), p1, "genres");
            }
            public static final class Members implements android.provider.MediaStore.Audio.AudioColumns {
                public static final String AUDIO_ID = "audio_id";
                public static final String CONTENT_DIRECTORY = "members";
                public static final String DEFAULT_SORT_ORDER = "title_key";
                public static final String GENRE_ID = "genre_id";
                public Members() {
                    throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Genres.Members#<init>()");
                }
                public static android.net.Uri getContentUri(String p0, long p1) {
                    return member(Genres.getContentUri(p0), p1, "members");
                }
            }
        }
        public static interface GenresColumns {
            public static final String NAME = "name";
        }
        public static final class Media implements android.provider.MediaStore.Audio.AudioColumns {
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/audio";
            public static final String DEFAULT_SORT_ORDER = "title_key";
            public static final String ENTRY_CONTENT_TYPE = "vnd.android.cursor.item/audio";
            public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            public static final String EXTRA_MAX_BYTES = "android.provider.MediaStore.extra.MAX_BYTES";
            public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            public static final String RECORD_SOUND_ACTION = "android.provider.MediaStore.RECORD_SOUND";
            public Media() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Media#<init>()");
            }
            public static android.net.Uri getContentUri(String p0) {
                return content(p0, "audio", "media");
            }
            public static android.net.Uri getContentUri(String p0, long p1) {
                return android.content.ContentUris.withAppendedId(getContentUri(p0), p1);
            }
            @Deprecated public static android.net.Uri getContentUriForPath(String p0) {
                return EXTERNAL_CONTENT_URI;
            }
        }
        @Deprecated public static final class Playlists implements android.provider.BaseColumns, android.provider.MediaStore.Audio.PlaylistsColumns {
            @Deprecated public static final String CONTENT_TYPE = "vnd.android.cursor.dir/playlist";
            @Deprecated public static final String DEFAULT_SORT_ORDER = "name";
            @Deprecated public static final String ENTRY_CONTENT_TYPE = "vnd.android.cursor.item/playlist";
            @Deprecated public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            @Deprecated public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            @Deprecated public Playlists() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Playlists#<init>()");
            }
            @Deprecated public static android.net.Uri getContentUri(String p0) {
                return content(p0, "audio", "playlists");
            }
            @Deprecated public static final class Members implements android.provider.MediaStore.Audio.AudioColumns {
                @Deprecated public static final String AUDIO_ID = "audio_id";
                @Deprecated public static final String CONTENT_DIRECTORY = "members";
                @Deprecated public static final String DEFAULT_SORT_ORDER = "play_order";
                @Deprecated public static final String PLAYLIST_ID = "playlist_id";
                @Deprecated public static final String PLAY_ORDER = "play_order";
                @Deprecated public static final String _ID = "_id";
                @Deprecated public Members() {
                    throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Playlists.Members#<init>()");
                }
                @Deprecated public static android.net.Uri getContentUri(String p0, long p1) {
                    return member(Playlists.getContentUri(p0), p1, "members");
                }
                @Deprecated public static boolean moveItem(android.content.ContentResolver p0, long p1, int p2, int p3) {
                    throw new droiduin.NotImplemented("android.provider.MediaStore.Audio.Playlists.Members#moveItem(android.content.ContentResolver,long,int,int)");
                }
            }
        }
        @Deprecated public static interface PlaylistsColumns extends android.provider.MediaStore.MediaColumns {
            @Deprecated public static final String DATA = "_data";
            @Deprecated public static final String DATE_ADDED = "date_added";
            @Deprecated public static final String DATE_MODIFIED = "date_modified";
            @Deprecated public static final String NAME = "name";
        }
        public static final class Radio {
            public static final String ENTRY_CONTENT_TYPE = "vnd.android.cursor.item/radio";
            Radio() {
            }
        }
    }
    public static interface DownloadColumns extends android.provider.MediaStore.MediaColumns {
        public static final String DOWNLOAD_URI = "download_uri";
        public static final String REFERER_URI = "referer_uri";
    }
    public static final class Downloads implements android.provider.MediaStore.DownloadColumns {
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/download";
        public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
        public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
        Downloads() {
        }
        public static android.net.Uri getContentUri(String p0) {
            return content(p0, "downloads");
        }
        public static android.net.Uri getContentUri(String p0, long p1) {
            return android.content.ContentUris.withAppendedId(getContentUri(p0), p1);
        }
    }
    public static final class Files {
        public Files() {
            throw new droiduin.NotImplemented("android.provider.MediaStore.Files#<init>()");
        }
        public static android.net.Uri getContentUri(String p0) {
            return content(p0, "file");
        }
        public static android.net.Uri getContentUri(String p0, long p1) {
            return android.content.ContentUris.withAppendedId(getContentUri(p0), p1);
        }
        public static interface FileColumns extends android.provider.MediaStore.MediaColumns {
            public static final String MEDIA_TYPE = "media_type";
            public static final int MEDIA_TYPE_AUDIO = 2;
            public static final int MEDIA_TYPE_DOCUMENT = 6;
            public static final int MEDIA_TYPE_IMAGE = 1;
            public static final int MEDIA_TYPE_NONE = 0;
            @Deprecated public static final int MEDIA_TYPE_PLAYLIST = 4;
            public static final int MEDIA_TYPE_SUBTITLE = 5;
            public static final int MEDIA_TYPE_VIDEO = 3;
            public static final String MIME_TYPE = "mime_type";
            public static final String PARENT = "parent";
        }
    }
    public static final class Images {
        public Images() {
            throw new droiduin.NotImplemented("android.provider.MediaStore.Images#<init>()");
        }
        public static interface ImageColumns extends android.provider.MediaStore.MediaColumns {
            public static final String DESCRIPTION = "description";
            public static final String EXPOSURE_TIME = "exposure_time";
            public static final String F_NUMBER = "f_number";
            public static final String ISO = "iso";
            public static final String IS_PRIVATE = "isprivate";
            @Deprecated public static final String LATITUDE = "latitude";
            @Deprecated public static final String LONGITUDE = "longitude";
            @Deprecated public static final String MINI_THUMB_MAGIC = "mini_thumb_magic";
            @Deprecated public static final String PICASA_ID = "picasa_id";
            public static final String SCENE_CAPTURE_TYPE = "scene_capture_type";
        }
        public static final class Media implements android.provider.MediaStore.Images.ImageColumns {
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/image";
            public static final String DEFAULT_SORT_ORDER = "bucket_display_name";
            public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            public Media() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Images.Media#<init>()");
            }
            @Deprecated public static android.graphics.Bitmap getBitmap(android.content.ContentResolver p0, android.net.Uri p1) throws java.io.FileNotFoundException, java.io.IOException {
                java.io.InputStream input = p0.openInputStream(p1);
                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(input);
                input.close();
                return bitmap;
            }
            public static android.net.Uri getContentUri(String p0) {
                return content(p0, "images", "media");
            }
            public static android.net.Uri getContentUri(String p0, long p1) {
                return android.content.ContentUris.withAppendedId(getContentUri(p0), p1);
            }
            /** Decodes the file at {@code p1} and inserts it as {@link #insertImage(android.content.ContentResolver, android.graphics.Bitmap, String, String)}. */
            @Deprecated public static String insertImage(android.content.ContentResolver p0, String p1, String p2, String p3) throws java.io.FileNotFoundException {
                if (!new java.io.File(p1).isFile()) {
                    throw new java.io.FileNotFoundException(p1);
                }
                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(p1);
                if (bitmap == null) {
                    return null;
                }
                return insertImage(p0, bitmap, p2, p3);
            }
            /**
             * A pending JPEG in {@code Pictures/}, written and then published; on failure the
             * item is deleted and null returned. Returns the item's URI as a string.
             */
            @Deprecated public static String insertImage(android.content.ContentResolver p0, android.graphics.Bitmap p1, String p2, String p3) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(MediaColumns.DISPLAY_NAME, p2 != null && !p2.isEmpty() ? p2 : "Image");
                values.put(MediaColumns.TITLE, p2);
                values.put(ImageColumns.DESCRIPTION, p3);
                values.put(MediaColumns.MIME_TYPE, "image/jpeg");
                values.put(MediaColumns.IS_PENDING, 1);
                android.net.Uri uri = p0.insert(EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    return null;
                }
                try (java.io.OutputStream out = p0.openOutputStream(uri)) {
                    p1.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
                    values.clear();
                    values.put(MediaColumns.IS_PENDING, 0);
                    p0.update(uri, values, null, null);
                    return uri.toString();
                } catch (java.io.IOException | RuntimeException e) {
                    android.util.Log.w("MediaStore", "Failed to insert image", e);
                    p0.delete(uri, null, null);
                    return null;
                }
            }
            @Deprecated public static android.database.Cursor query(android.content.ContentResolver p0, android.net.Uri p1, String[] p2) {
                return p0.query(p1, p2, null, null, DEFAULT_SORT_ORDER);
            }
            @Deprecated public static android.database.Cursor query(android.content.ContentResolver p0, android.net.Uri p1, String[] p2, String p3, String p4) {
                return p0.query(p1, p2, p3, null, p4 == null ? DEFAULT_SORT_ORDER : p4);
            }
            @Deprecated public static android.database.Cursor query(android.content.ContentResolver p0, android.net.Uri p1, String[] p2, String p3, String[] p4, String p5) {
                return p0.query(p1, p2, p3, p4, p5 == null ? DEFAULT_SORT_ORDER : p5);
            }
        }
        @Deprecated public static class Thumbnails implements android.provider.BaseColumns {
            @Deprecated public static final String DATA = "_data";
            @Deprecated public static final String DEFAULT_SORT_ORDER = "image_id ASC";
            @Deprecated public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            @Deprecated public static final int FULL_SCREEN_KIND = 2;
            @Deprecated public static final String HEIGHT = "height";
            @Deprecated public static final String IMAGE_ID = "image_id";
            @Deprecated public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            @Deprecated public static final String KIND = "kind";
            @Deprecated public static final int MICRO_KIND = 3;
            @Deprecated public static final int MINI_KIND = 1;
            @Deprecated public static final String THUMB_DATA = "thumb_data";
            @Deprecated public static final String WIDTH = "width";
            @Deprecated public Thumbnails() {
            }
            @Deprecated public static void cancelThumbnailRequest(android.content.ContentResolver p0, long p1) {
                InternalThumbnails.cancel(
                        android.content.ContentUris.withAppendedId(Images.Media.EXTERNAL_CONTENT_URI, p1));
            }
            @Deprecated public static void cancelThumbnailRequest(android.content.ContentResolver p0, long p1, long p2) {
                cancelThumbnailRequest(p0, p1);
            }
            @Deprecated public static android.net.Uri getContentUri(String p0) {
                return content(p0, "images", "thumbnails");
            }
            @Deprecated public static android.util.Size getKindSize(int p0) {
                return InternalThumbnails.kindSize(p0);
            }
            @Deprecated public static android.graphics.Bitmap getThumbnail(android.content.ContentResolver p0, long p1, int p2, android.graphics.BitmapFactory.Options p3) {
                return InternalThumbnails.get(p0,
                        android.content.ContentUris.withAppendedId(Images.Media.EXTERNAL_CONTENT_URI, p1), p2);
            }
            @Deprecated public static android.graphics.Bitmap getThumbnail(android.content.ContentResolver p0, long p1, long p2, int p3, android.graphics.BitmapFactory.Options p4) {
                return getThumbnail(p0, p1, p3, p4);
            }
            @Deprecated public static final android.database.Cursor query(android.content.ContentResolver p0, android.net.Uri p1, String[] p2) {
                return p0.query(p1, p2, null, null, DEFAULT_SORT_ORDER);
            }
            @Deprecated public static final android.database.Cursor queryMiniThumbnail(android.content.ContentResolver p0, long p1, int p2, String[] p3) {
                return p0.query(EXTERNAL_CONTENT_URI, p3,
                        IMAGE_ID + " = " + p1 + " AND " + KIND + " = " + p2, null, null);
            }
            @Deprecated public static final android.database.Cursor queryMiniThumbnails(android.content.ContentResolver p0, android.net.Uri p1, int p2, String[] p3) {
                return p0.query(p1, p3, "kind = " + p2, null, DEFAULT_SORT_ORDER);
            }
        }
    }
    public static interface MediaColumns extends android.provider.BaseColumns {
        public static final String ALBUM = "album";
        public static final String ALBUM_ARTIST = "album_artist";
        public static final String ARTIST = "artist";
        public static final String AUTHOR = "author";
        public static final String BITRATE = "bitrate";
        public static final String BUCKET_DISPLAY_NAME = "bucket_display_name";
        public static final String BUCKET_ID = "bucket_id";
        public static final String CAPTURE_FRAMERATE = "capture_framerate";
        public static final String CD_TRACK_NUMBER = "cd_track_number";
        public static final String COMPILATION = "compilation";
        public static final String COMPOSER = "composer";
        public static final String DATA = "_data";
        public static final String DATE_ADDED = "date_added";
        public static final String DATE_EXPIRES = "date_expires";
        public static final String DATE_MODIFIED = "date_modified";
        public static final String DATE_TAKEN = "datetaken";
        public static final String DISC_NUMBER = "disc_number";
        public static final String DISPLAY_NAME = "_display_name";
        public static final String DOCUMENT_ID = "document_id";
        public static final String DURATION = "duration";
        public static final String GENERATION_ADDED = "generation_added";
        public static final String GENERATION_MODIFIED = "generation_modified";
        public static final String GENRE = "genre";
        public static final String HEIGHT = "height";
        public static final String INFERRED_DATE = "inferred_date";
        public static final String INSTANCE_ID = "instance_id";
        public static final String IS_DOWNLOAD = "is_download";
        public static final String IS_DRM = "is_drm";
        public static final String IS_FAVORITE = "is_favorite";
        public static final String IS_PENDING = "is_pending";
        public static final String IS_TRASHED = "is_trashed";
        public static final String MIME_TYPE = "mime_type";
        public static final String NUM_TRACKS = "num_tracks";
        public static final String OEM_METADATA = "oem_metadata";
        public static final String ORIENTATION = "orientation";
        public static final String ORIGINAL_DOCUMENT_ID = "original_document_id";
        public static final String OWNER_PACKAGE_NAME = "owner_package_name";
        public static final String RELATIVE_PATH = "relative_path";
        public static final String RESOLUTION = "resolution";
        public static final String SIZE = "_size";
        public static final String TITLE = "title";
        public static final String VOLUME_NAME = "volume_name";
        public static final String WIDTH = "width";
        public static final String WRITER = "writer";
        public static final String XMP = "xmp";
        public static final String YEAR = "year";
    }
    public static class PickerMediaColumns {
        public static final String DATA = "_data";
        public static final String DATE_TAKEN = "datetaken";
        public static final String DISPLAY_NAME = "_display_name";
        public static final String DURATION_MILLIS = "duration";
        public static final String HEIGHT = "height";
        public static final String MIME_TYPE = "mime_type";
        public static final String ORIENTATION = "orientation";
        public static final String SIZE = "_size";
        public static final String WIDTH = "width";
        PickerMediaColumns() {
        }
    }
    public static final class Video {
        public static final String DEFAULT_SORT_ORDER = "_display_name";
        public Video() {
            throw new droiduin.NotImplemented("android.provider.MediaStore.Video#<init>()");
        }
        @Deprecated public static android.database.Cursor query(android.content.ContentResolver p0, android.net.Uri p1, String[] p2) {
            return p0.query(p1, p2, null, null, DEFAULT_SORT_ORDER);
        }
        public static final class Media implements android.provider.MediaStore.Video.VideoColumns {
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/video";
            public static final String DEFAULT_SORT_ORDER = "title";
            public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            public Media() {
                throw new droiduin.NotImplemented("android.provider.MediaStore.Video.Media#<init>()");
            }
            public static android.net.Uri getContentUri(String p0) {
                return content(p0, "video", "media");
            }
            public static android.net.Uri getContentUri(String p0, long p1) {
                return android.content.ContentUris.withAppendedId(getContentUri(p0), p1);
            }
        }
        @Deprecated public static class Thumbnails implements android.provider.BaseColumns {
            @Deprecated public static final String DATA = "_data";
            @Deprecated public static final String DEFAULT_SORT_ORDER = "video_id ASC";
            @Deprecated public static final android.net.Uri EXTERNAL_CONTENT_URI = getContentUri(VOLUME_EXTERNAL);
            @Deprecated public static final int FULL_SCREEN_KIND = 2;
            @Deprecated public static final String HEIGHT = "height";
            @Deprecated public static final android.net.Uri INTERNAL_CONTENT_URI = getContentUri(VOLUME_INTERNAL);
            @Deprecated public static final String KIND = "kind";
            @Deprecated public static final int MICRO_KIND = 3;
            @Deprecated public static final int MINI_KIND = 1;
            @Deprecated public static final String VIDEO_ID = "video_id";
            @Deprecated public static final String WIDTH = "width";
            @Deprecated public Thumbnails() {
            }
            @Deprecated public static void cancelThumbnailRequest(android.content.ContentResolver p0, long p1) {
                InternalThumbnails.cancel(
                        android.content.ContentUris.withAppendedId(Video.Media.EXTERNAL_CONTENT_URI, p1));
            }
            @Deprecated public static void cancelThumbnailRequest(android.content.ContentResolver p0, long p1, long p2) {
                cancelThumbnailRequest(p0, p1);
            }
            @Deprecated public static android.net.Uri getContentUri(String p0) {
                return content(p0, "video", "thumbnails");
            }
            @Deprecated public static android.util.Size getKindSize(int p0) {
                return InternalThumbnails.kindSize(p0);
            }
            @Deprecated public static android.graphics.Bitmap getThumbnail(android.content.ContentResolver p0, long p1, int p2, android.graphics.BitmapFactory.Options p3) {
                return InternalThumbnails.get(p0,
                        android.content.ContentUris.withAppendedId(Video.Media.EXTERNAL_CONTENT_URI, p1), p2);
            }
            @Deprecated public static android.graphics.Bitmap getThumbnail(android.content.ContentResolver p0, long p1, long p2, int p3, android.graphics.BitmapFactory.Options p4) {
                return getThumbnail(p0, p1, p3, p4);
            }
        }
        public static interface VideoColumns extends android.provider.MediaStore.MediaColumns {
            public static final String BOOKMARK = "bookmark";
            public static final String CATEGORY = "category";
            public static final String COLOR_RANGE = "color_range";
            public static final String COLOR_STANDARD = "color_standard";
            public static final String COLOR_TRANSFER = "color_transfer";
            public static final String DESCRIPTION = "description";
            public static final String IS_PRIVATE = "isprivate";
            public static final String LANGUAGE = "language";
            @Deprecated public static final String LATITUDE = "latitude";
            @Deprecated public static final String LONGITUDE = "longitude";
            @Deprecated public static final String MINI_THUMB_MAGIC = "mini_thumb_magic";
            public static final String TAGS = "tags";
        }
    }

    /**
     * The deprecated thumbnail loaders, as AOSP's {@code InternalThumbnails}: a
     * {@link android.content.ContentResolver#loadThumbnail} of the kind's size, cancellable
     * while it runs; null when the provider has none.
     */
    private static final class InternalThumbnails {
        private static final java.util.HashMap<android.net.Uri, android.os.CancellationSignal>
                sPending = new java.util.HashMap<>();

        static android.util.Size kindSize(int kind) {
            switch (kind) {
                case Images.Thumbnails.MICRO_KIND:
                    return new android.util.Size(96, 96);
                case Images.Thumbnails.FULL_SCREEN_KIND:
                    return new android.util.Size(1024, 786);
                case Images.Thumbnails.MINI_KIND:
                    return new android.util.Size(512, 384);
                default:
                    throw new IllegalArgumentException("Unsupported kind: " + kind);
            }
        }

        static android.graphics.Bitmap get(android.content.ContentResolver cr,
                android.net.Uri uri, int kind) {
            android.util.Size size = kindSize(kind);
            android.os.CancellationSignal signal;
            synchronized (sPending) {
                signal = sPending.get(uri);
                if (signal == null) {
                    signal = new android.os.CancellationSignal();
                    sPending.put(uri, signal);
                }
            }
            try {
                return cr.loadThumbnail(uri, size, signal);
            } catch (java.io.IOException e) {
                android.util.Log.w("MediaStore", "Failed to obtain thumbnail for " + uri, e);
                return null;
            } finally {
                synchronized (sPending) {
                    sPending.remove(uri);
                }
            }
        }

        static void cancel(android.net.Uri uri) {
            synchronized (sPending) {
                android.os.CancellationSignal signal = sPending.get(uri);
                if (signal != null) {
                    signal.cancel();
                }
            }
        }
    }
}
