package droiduin.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.util.List;
import java.util.Map;

/**
 * Android's built-in content providers (contacts, call log, media, user dictionary, calendar,
 * blocked numbers, SMS/MMS), inert and empty. No host data is exposed: every query returns an
 * empty cursor whose columns are the requested projection, or the table's usual columns when
 * the projection is null, so loaders and {@code getColumnIndexOrThrow} work. {@code getType}
 * returns the contract MIME types. Writes are dropped the way a provider that refuses them
 * reports it ({@code insert} returns null, {@code update}/{@code delete}/{@code bulkInsert}
 * return 0) rather than throwing, since apps that hold the permission do not expect a
 * {@code SecurityException}. Files are never found. {@link Providers#get} falls back to these
 * after the app's own providers. Documents picked from the desktop have a real provider,
 * {@link HostDocumentsProvider}, under ExternalStorageProvider's authority.
 */
final class SystemProviders {
    private SystemProviders() {}

    /** The built-in provider for {@code authority}, or null. */
    static ContentProvider get(String authority) {
        return BY_AUTHORITY.get(authority);
    }

    /**
     * One collection: a path prefix ({@code *} matches any one segment; empty is the whole
     * authority), its directory and item MIME types (null when Android derives them from the row) and its usual columns.
     */
    private record Table(String[] path, String dirType, String itemType, String[] columns) {
        Table(String path, String dirType, String itemType, String columns) {
            this(path.isEmpty() ? new String[0] : path.split("/"), dirType, itemType, columns.split(" "));
        }

        /** How many leading segments of {@code segments} this table's path matches, or -1. */
        int match(List<String> segments) {
            if (segments.size() < path.length) {
                return -1;
            }
            for (int i = 0; i < path.length; i++) {
                if (!path[i].equals("*") && !path[i].equals(segments.get(i))) {
                    return -1;
                }
            }
            return path.length;
        }
    }

    /** A read-only provider over a few empty tables. */
    private static final class EmptyProvider extends ContentProvider {
        private final Table[] mTables;

        EmptyProvider(Table... tables) {
            mTables = tables;
        }

        /** The table with the longest path matching {@code uri}, or null. */
        private Table table(Uri uri) {
            List<String> segments = uri.getPathSegments();
            Table best = null;
            int bestLength = -1;
            for (Table t : mTables) {
                int n = t.match(segments);
                if (n > bestLength) {
                    best = t;
                    bestLength = n;
                }
            }
            return best;
        }

        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection,
                String[] selectionArgs, String sortOrder) {
            if (projection == null) {
                Table t = table(uri);
                projection = t != null ? t.columns : new String[] {"_id"};
            }
            return new MatrixCursor(projection, 0);
        }

        /** The item type when the path ends in a row id right after the table, else the dir type. */
        @Override
        public String getType(Uri uri) {
            Table t = table(uri);
            if (t == null) {
                return null;
            }
            List<String> segments = uri.getPathSegments();
            if (segments.size() == t.path.length + 1
                    && segments.get(segments.size() - 1).matches("\\d+")) {
                return t.itemType;
            }
            return t.dirType;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int bulkInsert(Uri uri, ContentValues[] values) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection,
                String[] selectionArgs) {
            return 0;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            throw new FileNotFoundException("No file at " + uri);
        }

        @Override
        public AssetFileDescriptor openAssetFile(Uri uri, String mode)
                throws FileNotFoundException {
            throw new FileNotFoundException("No file at " + uri);
        }
    }

    // Usual columns, from the contracts' column interfaces.
    private static final String CONTACT = "_id lookup display_name display_name_alt"
            + " display_name_source phonetic_name sort_key starred pinned has_phone_number"
            + " photo_id photo_file_id photo_uri photo_thumb_uri custom_ringtone"
            + " send_to_voicemail times_contacted last_time_contacted in_visible_group"
            + " name_raw_contact_id contact_last_updated_timestamp contact_presence"
            + " contact_status";
    private static final String RAW_CONTACT = "_id contact_id account_name account_type"
            + " data_set sourceid version dirty deleted display_name display_name_alt starred"
            + " times_contacted last_time_contacted custom_ringtone send_to_voicemail"
            + " aggregation_mode";
    private static final String DATA = "_id raw_contact_id contact_id mimetype is_primary"
            + " is_super_primary data1 data2 data3 data4 data5 data6 data7 data8 data9 data10"
            + " data11 data12 data13 data14 data15 data_version lookup display_name"
            + " display_name_alt photo_id photo_uri photo_thumb_uri starred account_name"
            + " account_type in_visible_group times_used last_time_used";
    private static final String PHONE_LOOKUP = "_id contact_id data_id lookup display_name"
            + " type label number normalized_number photo_id photo_uri photo_thumb_uri starred"
            + " custom_ringtone send_to_voicemail in_visible_group has_phone_number";
    private static final String GROUP = "_id title notes system_id account_name account_type"
            + " sourceid group_visible deleted should_sync auto_add favorites"
            + " group_is_read_only";
    private static final String DIRECTORY = "_id packageName typeResourceId displayName"
            + " authority accountName accountType exportSupport shortcutSupport photoSupport";
    private static final String CALL = "_id number presentation date duration type new name"
            + " numbertype numberlabel countryiso voicemail_uri is_read geocoded_location"
            + " lookup_uri matched_number normalized_number photo_id photo_uri formatted_number"
            + " features data_usage subscription_component_name subscription_id transcription"
            + " via_number post_dial_digits phone_account_address last_modified";
    private static final String MEDIA = "_id _data _display_name _size mime_type title"
            + " date_added date_modified datetaken bucket_id bucket_display_name relative_path"
            + " volume_name width height orientation duration is_pending owner_package_name"
            + " artist album album_id artist_id";
    private static final String THUMBNAIL = "_id _data image_id video_id kind width height";
    private static final String EVENT = "_id calendar_id title description eventLocation"
            + " dtstart dtend duration allDay eventTimezone eventEndTimezone rrule rdate exrule"
            + " exdate eventColor displayColor availability hasAlarm hasAttendeeData organizer"
            + " deleted accessLevel";
    private static final String SMS = "_id thread_id address person date date_sent protocol"
            + " read status type reply_path_present subject body service_center locked sub_id"
            + " error_code creator seen";
    private static final String MMS = "_id thread_id date date_sent msg_box read m_id sub"
            + " sub_cs ct_t m_type m_size exp tr_id st seen sub_id creator locked";
    private static final String THREAD = "_id date message_count recipient_ids snippet"
            + " snippet_cs read archived type error has_attachment";

    private static final Map<String, ContentProvider> BY_AUTHORITY = Map.of(
            "com.android.contacts", new EmptyProvider(
                    new Table("contacts", "vnd.android.cursor.dir/contact",
                            "vnd.android.cursor.item/contact", CONTACT),
                    new Table("contacts/lookup", "vnd.android.cursor.item/contact",
                            "vnd.android.cursor.item/contact", CONTACT),
                    new Table("contacts/as_vcard", "text/x-vcard", "text/x-vcard", "_id"),
                    new Table("contacts/as_multi_vcard", "text/x-vcard", "text/x-vcard", "_id"),
                    new Table("raw_contacts", "vnd.android.cursor.dir/raw_contact",
                            "vnd.android.cursor.item/raw_contact", RAW_CONTACT),
                    new Table("data", "vnd.android.cursor.dir/data", null, DATA),
                    new Table("data/phones", "vnd.android.cursor.dir/phone_v2",
                            "vnd.android.cursor.item/phone_v2", DATA),
                    new Table("data/emails", "vnd.android.cursor.dir/email_v2",
                            "vnd.android.cursor.item/email_v2", DATA),
                    new Table("data/postals", "vnd.android.cursor.dir/postal-address_v2",
                            "vnd.android.cursor.item/postal-address_v2", DATA),
                    new Table("data/callables", null, null, DATA),
                    new Table("data/contactables", null, null, DATA),
                    new Table("phone_lookup", "vnd.android.cursor.dir/phone_lookup",
                            "vnd.android.cursor.dir/phone_lookup", PHONE_LOOKUP),
                    new Table("groups", "vnd.android.cursor.dir/group",
                            "vnd.android.cursor.item/group", GROUP),
                    new Table("groups_summary", "vnd.android.cursor.dir/group",
                            "vnd.android.cursor.item/group", GROUP + " summ_count"),
                    new Table("profile", "vnd.android.cursor.item/contact",
                            "vnd.android.cursor.item/contact", CONTACT),
                    new Table("profile/raw_contacts", "vnd.android.cursor.dir/raw_contact",
                            "vnd.android.cursor.item/raw_contact", RAW_CONTACT),
                    new Table("profile/as_vcard", "text/x-vcard", "text/x-vcard", "_id"),
                    new Table("directories", "vnd.android.cursor.dir/contact_directories",
                            "vnd.android.cursor.item/contact_directory", DIRECTORY),
                    new Table("settings", "vnd.android.cursor.dir/setting",
                            "vnd.android.cursor.item/setting",
                            "account_name account_type ungrouped_visible should_sync"),
                    new Table("provider_status", "vnd.android.cursor.dir/provider_status",
                            null, "status"),
                    new Table("deleted_contacts", null, null,
                            "contact_id contact_deleted_timestamp"),
                    new Table("aggregation_exceptions",
                            "vnd.android.cursor.dir/aggregation_exception",
                            "vnd.android.cursor.item/aggregation_exception",
                            "_id type raw_contact_id1 raw_contact_id2"),
                    new Table("raw_contact_entities", "vnd.android.cursor.dir/raw_contact_entity",
                            null, RAW_CONTACT + " data_id"),
                    new Table("status_updates", "vnd.android.cursor.dir/status-update",
                            "vnd.android.cursor.item/status-update",
                            "presence_data_id mode chat_capability status status_ts")),
            "call_log", new EmptyProvider(
                    new Table("calls", "vnd.android.cursor.dir/calls",
                            "vnd.android.cursor.item/calls", CALL)),
            "media", new EmptyProvider(
                    new Table("*/images/media", "vnd.android.cursor.dir/image", null, MEDIA),
                    new Table("*/images/thumbnails", null, null, THUMBNAIL),
                    new Table("*/video/media", "vnd.android.cursor.dir/video", null, MEDIA),
                    new Table("*/video/thumbnails", null, null, THUMBNAIL),
                    new Table("*/audio/media", "vnd.android.cursor.dir/audio", null, MEDIA),
                    new Table("*/audio/albums", "vnd.android.cursor.dir/albums",
                            "vnd.android.cursor.item/album", "_id album album_id album_key"
                            + " artist artist_id artist_key numsongs first_year last_year"),
                    new Table("*/audio/artists", "vnd.android.cursor.dir/artists",
                            "vnd.android.cursor.item/artist",
                            "_id artist artist_key number_of_albums number_of_tracks"),
                    new Table("*/audio/genres", "vnd.android.cursor.dir/genre",
                            "vnd.android.cursor.item/genre", "_id name"),
                    new Table("*/audio/playlists", "vnd.android.cursor.dir/playlist",
                            "vnd.android.cursor.item/playlist",
                            "_id name _data date_added date_modified"),
                    new Table("*/downloads", "vnd.android.cursor.dir/download", null,
                            MEDIA + " download_uri referer_uri"),
                    new Table("*/file", null, null, MEDIA + " media_type parent")),
            "user_dictionary", new EmptyProvider(
                    new Table("words", "vnd.android.cursor.dir/vnd.google.userword",
                            "vnd.android.cursor.item/vnd.google.userword",
                            "_id word frequency locale appid shortcut")),
            "com.android.calendar", new EmptyProvider(
                    new Table("calendars", null, null, "_id account_name account_type name"
                            + " calendar_displayName calendar_color calendar_access_level"
                            + " ownerAccount visible sync_events calendar_timezone isPrimary"),
                    new Table("events", "vnd.android.cursor.dir/event",
                            "vnd.android.cursor.item/event", EVENT),
                    new Table("instances", "vnd.android.cursor.dir/event-instance", null,
                            "_id event_id begin end startDay endDay startMinute endMinute"
                            + " calendar_id title description eventLocation allDay"
                            + " eventTimezone displayColor availability hasAlarm"),
                    new Table("attendees", null, null, "_id event_id attendeeName"
                            + " attendeeEmail attendeeRelationship attendeeType attendeeStatus"),
                    new Table("reminders", "vnd.android.cursor.dir/reminder",
                            "vnd.android.cursor.item/reminder", "_id event_id minutes method"),
                    new Table("calendar_alerts", "vnd.android.cursor.dir/calendar-alert",
                            "vnd.android.cursor.item/calendar-alert",
                            "_id event_id begin end alarmTime state minutes"),
                    new Table("colors", null, null,
                            "_id account_name account_type color_type color_index color")),
            "com.android.blockednumber", new EmptyProvider(
                    new Table("blocked", "vnd.android.cursor.dir/blocked_number",
                            "vnd.android.cursor.item/blocked_number",
                            "_id original_number e164_number")),
            "sms", new EmptyProvider(
                    new Table("", "vnd.android-dir/sms", "vnd.android/sms", SMS)),
            "mms", new EmptyProvider(
                    new Table("", "vnd.android-dir/mms", null, MMS)),
            "mms-sms", new EmptyProvider(
                    new Table("", "vnd.android-dir/mms-sms", null, THREAD)),
            HostDocuments.AUTHORITY, new HostDocumentsProvider());
}
