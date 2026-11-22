package android.provider;

/**
 * Contacts provider contract: constants and helpers. The {@code com.android.contacts} authority
 * is answered by an empty, read-only provider ({@code droiduin.app.SystemProviders}): no host
 * contacts are exposed, so the lookup helpers find nothing. The type label helpers of {@link CommonDataKinds.Phone}, {@link CommonDataKinds.Email} and
 * {@link CommonDataKinds.StructuredPostal} return framework-res's labels (AOSP
 * {@code com.android.internal.R.string.*Type*}, looked up by name).
 */
public final class ContactsContract {
    public static final String AUTHORITY = "com.android.contacts";
    public static final android.net.Uri AUTHORITY_URI = android.net.Uri.parse("content://com.android.contacts");
    public static final String CALLER_IS_SYNCADAPTER = "caller_is_syncadapter";
    public static final String DEFERRED_SNIPPETING = "deferred_snippeting";
    public static final String DEFERRED_SNIPPETING_QUERY = "deferred_snippeting_query";
    public static final String DIRECTORY_PARAM_KEY = "directory";
    public static final String LIMIT_PARAM_KEY = "limit";
    public static final String PRIMARY_ACCOUNT_NAME = "name_for_primary_account";
    public static final String PRIMARY_ACCOUNT_TYPE = "type_for_primary_account";
    public static final String REMOVE_DUPLICATE_ENTRIES = "remove_duplicate_entries";
    public static final String STREQUENT_PHONE_ONLY = "strequent_phone_only";
    public ContactsContract() {
        throw new droiduin.NotImplemented("android.provider.ContactsContract#<init>()");
    }
    public static boolean isProfileId(long p0) {
        return p0 >= Profile.MIN_ID;
    }
    public static final class AggregationExceptions implements android.provider.BaseColumns {
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/aggregation_exception";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/aggregation_exception";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/aggregation_exceptions");
        public static final String RAW_CONTACT_ID1 = "raw_contact_id1";
        public static final String RAW_CONTACT_ID2 = "raw_contact_id2";
        public static final String TYPE = "type";
        public static final int TYPE_AUTOMATIC = 0;
        public static final int TYPE_KEEP_SEPARATE = 2;
        public static final int TYPE_KEEP_TOGETHER = 1;
        AggregationExceptions() {
        }
    }
    protected static interface BaseSyncColumns {
        public static final String SYNC1 = "sync1";
        public static final String SYNC2 = "sync2";
        public static final String SYNC3 = "sync3";
        public static final String SYNC4 = "sync4";
    }
    public static final class CommonDataKinds {
        CommonDataKinds() {
        }
        public static interface BaseTypes {
            public static final int TYPE_CUSTOM = 0;
        }
        public static final class Callable implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final android.net.Uri CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/callables/filter");
            public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data/callables");
            public static final android.net.Uri ENTERPRISE_CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/callables/filter_enterprise");
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public Callable() {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Callable#<init>()");
            }
        }
        protected static interface CommonColumns extends android.provider.ContactsContract.CommonDataKinds.BaseTypes {
            public static final String DATA = "data1";
            public static final String LABEL = "data3";
            public static final String TYPE = "data2";
        }
        public static final class Contactables implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final android.net.Uri CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/contactables/filter");
            public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data/contactables");
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String VISIBLE_CONTACTS_ONLY = "visible_contacts_only";
            public Contactables() {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Contactables#<init>()");
            }
        }
        public static final class Email implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String ADDRESS = "data1";
            public static final android.net.Uri CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/emails/filter");
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/email_v2";
            public static final android.net.Uri CONTENT_LOOKUP_URI = android.net.Uri.parse("content://com.android.contacts/data/emails/lookup");
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/email_v2";
            public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data/emails");
            public static final String DISPLAY_NAME = "data4";
            public static final android.net.Uri ENTERPRISE_CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/emails/filter_enterprise");
            public static final android.net.Uri ENTERPRISE_CONTENT_LOOKUP_URI = android.net.Uri.parse("content://com.android.contacts/data/emails/lookup_enterprise");
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final int TYPE_HOME = 1;
            public static final int TYPE_MOBILE = 4;
            public static final int TYPE_OTHER = 3;
            public static final int TYPE_WORK = 2;
            Email() {
            }
            public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                if (p1 == TYPE_CUSTOM && !android.text.TextUtils.isEmpty(p2)) {
                    return p2;
                }
                return p0.getText(droiduin.view.PrivateRes.id(p0, "string", typeLabelName(p1)));
            }
            public static int getTypeLabelResource(int p0) {
                return droiduin.view.PrivateRes.id(android.content.res.Resources.getSystem(), "string",
                        typeLabelName(p0));
            }

            /** The framework-res string name of {@code type}'s label (AOSP's table). */
            private static String typeLabelName(int type) {
                return switch (type) {
                    case TYPE_HOME -> "emailTypeHome";
                    case TYPE_WORK -> "emailTypeWork";
                    case TYPE_OTHER -> "emailTypeOther";
                    case TYPE_MOBILE -> "emailTypeMobile";
                    default -> "emailTypeCustom";
                };
            }
        }
        public static final class Event implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/contact_event";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String START_DATE = "data1";
            public static final int TYPE_ANNIVERSARY = 1;
            public static final int TYPE_BIRTHDAY = 3;
            public static final int TYPE_OTHER = 2;
            Event() {
            }
            public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Event#getTypeLabel(android.content.res.Resources,int,java.lang.CharSequence)");
            }
            public static int getTypeResource(Integer p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Event#getTypeResource(java.lang.Integer)");
            }
        }
        public static final class GroupMembership implements android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/group_membership";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String GROUP_ROW_ID = "data1";
            public static final String GROUP_SOURCE_ID = "group_sourceid";
            GroupMembership() {
            }
        }
        public static final class Identity implements android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/identity";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String IDENTITY = "data1";
            public static final String NAMESPACE = "data2";
            Identity() {
            }
        }
        @Deprecated public static final class Im implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            @Deprecated public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/im";
            @Deprecated public static final String CUSTOM_PROTOCOL = "data6";
            @Deprecated public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            @Deprecated public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            @Deprecated public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            @Deprecated public static final String PROTOCOL = "data5";
            @Deprecated public static final int PROTOCOL_AIM = 0;
            @Deprecated public static final int PROTOCOL_CUSTOM = -1;
            @Deprecated public static final int PROTOCOL_GOOGLE_TALK = 5;
            @Deprecated public static final int PROTOCOL_ICQ = 6;
            @Deprecated public static final int PROTOCOL_JABBER = 7;
            @Deprecated public static final int PROTOCOL_MSN = 1;
            @Deprecated public static final int PROTOCOL_NETMEETING = 8;
            @Deprecated public static final int PROTOCOL_QQ = 4;
            @Deprecated public static final int PROTOCOL_SKYPE = 3;
            @Deprecated public static final int PROTOCOL_YAHOO = 2;
            @Deprecated public static final int TYPE_HOME = 1;
            @Deprecated public static final int TYPE_OTHER = 3;
            @Deprecated public static final int TYPE_WORK = 2;
            Im() {
            }
            @Deprecated public static CharSequence getProtocolLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Im#getProtocolLabel(android.content.res.Resources,int,java.lang.CharSequence)");
            }
            @Deprecated public static int getProtocolLabelResource(int p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Im#getProtocolLabelResource(int)");
            }
            @Deprecated public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Im#getTypeLabel(android.content.res.Resources,int,java.lang.CharSequence)");
            }
            @Deprecated public static int getTypeLabelResource(int p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Im#getTypeLabelResource(int)");
            }
        }
        public static final class Nickname implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/nickname";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String NAME = "data1";
            public static final int TYPE_DEFAULT = 1;
            public static final int TYPE_INITIALS = 5;
            public static final int TYPE_MAIDEN_NAME = 3;
            @Deprecated public static final int TYPE_MAINDEN_NAME = 3;
            public static final int TYPE_OTHER_NAME = 2;
            public static final int TYPE_SHORT_NAME = 4;
            Nickname() {
            }
        }
        public static final class Note implements android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/note";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String NOTE = "data1";
            Note() {
            }
        }
        public static final class Organization implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String COMPANY = "data1";
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/organization";
            public static final String DEPARTMENT = "data5";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String JOB_DESCRIPTION = "data6";
            public static final String OFFICE_LOCATION = "data9";
            public static final String PHONETIC_NAME = "data8";
            public static final String PHONETIC_NAME_STYLE = "data10";
            public static final String SYMBOL = "data7";
            public static final String TITLE = "data4";
            public static final int TYPE_OTHER = 2;
            public static final int TYPE_WORK = 1;
            Organization() {
            }
            public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Organization#getTypeLabel(android.content.res.Resources,int,java.lang.CharSequence)");
            }
            public static int getTypeLabelResource(int p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Organization#getTypeLabelResource(int)");
            }
        }
        public static final class Phone implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final android.net.Uri CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/phones/filter");
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/phone_v2";
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/phone_v2";
            public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data/phones");
            public static final android.net.Uri ENTERPRISE_CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/data/phones/filter_enterprise");
            public static final android.net.Uri ENTERPRISE_CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data_enterprise/phones");
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String NORMALIZED_NUMBER = "data4";
            public static final String NUMBER = "data1";
            public static final String SEARCH_DISPLAY_NAME_KEY = "search_display_name";
            public static final String SEARCH_PHONE_NUMBER_KEY = "search_phone_number";
            public static final int TYPE_ASSISTANT = 19;
            public static final int TYPE_CALLBACK = 8;
            public static final int TYPE_CAR = 9;
            public static final int TYPE_COMPANY_MAIN = 10;
            public static final int TYPE_FAX_HOME = 5;
            public static final int TYPE_FAX_WORK = 4;
            public static final int TYPE_HOME = 1;
            public static final int TYPE_ISDN = 11;
            public static final int TYPE_MAIN = 12;
            public static final int TYPE_MMS = 20;
            public static final int TYPE_MOBILE = 2;
            public static final int TYPE_OTHER = 7;
            public static final int TYPE_OTHER_FAX = 13;
            public static final int TYPE_PAGER = 6;
            public static final int TYPE_RADIO = 14;
            public static final int TYPE_TELEX = 15;
            public static final int TYPE_TTY_TDD = 16;
            public static final int TYPE_WORK = 3;
            public static final int TYPE_WORK_MOBILE = 17;
            public static final int TYPE_WORK_PAGER = 18;
            Phone() {
            }
            public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                if ((p1 == TYPE_CUSTOM || p1 == TYPE_ASSISTANT) && !android.text.TextUtils.isEmpty(p2)) {
                    return p2;
                }
                return p0.getText(droiduin.view.PrivateRes.id(p0, "string", typeLabelName(p1)));
            }
            public static int getTypeLabelResource(int p0) {
                return droiduin.view.PrivateRes.id(android.content.res.Resources.getSystem(), "string",
                        typeLabelName(p0));
            }

            /** The framework-res string name of {@code type}'s label (AOSP's table). */
            private static String typeLabelName(int type) {
                return switch (type) {
                    case TYPE_HOME -> "phoneTypeHome";
                    case TYPE_MOBILE -> "phoneTypeMobile";
                    case TYPE_WORK -> "phoneTypeWork";
                    case TYPE_FAX_WORK -> "phoneTypeFaxWork";
                    case TYPE_FAX_HOME -> "phoneTypeFaxHome";
                    case TYPE_PAGER -> "phoneTypePager";
                    case TYPE_OTHER -> "phoneTypeOther";
                    case TYPE_CALLBACK -> "phoneTypeCallback";
                    case TYPE_CAR -> "phoneTypeCar";
                    case TYPE_COMPANY_MAIN -> "phoneTypeCompanyMain";
                    case TYPE_ISDN -> "phoneTypeIsdn";
                    case TYPE_MAIN -> "phoneTypeMain";
                    case TYPE_OTHER_FAX -> "phoneTypeOtherFax";
                    case TYPE_RADIO -> "phoneTypeRadio";
                    case TYPE_TELEX -> "phoneTypeTelex";
                    case TYPE_TTY_TDD -> "phoneTypeTtyTdd";
                    case TYPE_WORK_MOBILE -> "phoneTypeWorkMobile";
                    case TYPE_WORK_PAGER -> "phoneTypeWorkPager";
                    case TYPE_ASSISTANT -> "phoneTypeAssistant";
                    case TYPE_MMS -> "phoneTypeMms";
                    default -> "phoneTypeCustom";
                };
            }
        }
        public static final class Photo implements android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/photo";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String PHOTO = "data15";
            public static final String PHOTO_FILE_ID = "data14";
            Photo() {
            }
        }
        public static final class Relation implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/relation";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String NAME = "data1";
            public static final int TYPE_ASSISTANT = 1;
            public static final int TYPE_BROTHER = 2;
            public static final int TYPE_CHILD = 3;
            public static final int TYPE_DOMESTIC_PARTNER = 4;
            public static final int TYPE_FATHER = 5;
            public static final int TYPE_FRIEND = 6;
            public static final int TYPE_MANAGER = 7;
            public static final int TYPE_MOTHER = 8;
            public static final int TYPE_PARENT = 9;
            public static final int TYPE_PARTNER = 10;
            public static final int TYPE_REFERRED_BY = 11;
            public static final int TYPE_RELATIVE = 12;
            public static final int TYPE_SISTER = 13;
            public static final int TYPE_SPOUSE = 14;
            Relation() {
            }
            public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Relation#getTypeLabel(android.content.res.Resources,int,java.lang.CharSequence)");
            }
            public static int getTypeLabelResource(int p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.Relation#getTypeLabelResource(int)");
            }
        }
        @Deprecated public static final class SipAddress implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            @Deprecated public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/sip_address";
            @Deprecated public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            @Deprecated public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            @Deprecated public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            @Deprecated public static final String SIP_ADDRESS = "data1";
            @Deprecated public static final int TYPE_HOME = 1;
            @Deprecated public static final int TYPE_OTHER = 3;
            @Deprecated public static final int TYPE_WORK = 2;
            SipAddress() {
            }
            @Deprecated public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.SipAddress#getTypeLabel(android.content.res.Resources,int,java.lang.CharSequence)");
            }
            @Deprecated public static int getTypeLabelResource(int p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.CommonDataKinds.SipAddress#getTypeLabelResource(int)");
            }
        }
        public static final class StructuredName implements android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/name";
            public static final String DISPLAY_NAME = "data1";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String FAMILY_NAME = "data3";
            public static final String FULL_NAME_STYLE = "data10";
            public static final String GIVEN_NAME = "data2";
            public static final String MIDDLE_NAME = "data5";
            public static final String PHONETIC_FAMILY_NAME = "data9";
            public static final String PHONETIC_GIVEN_NAME = "data7";
            public static final String PHONETIC_MIDDLE_NAME = "data8";
            public static final String PHONETIC_NAME_STYLE = "data11";
            public static final String PREFIX = "data4";
            public static final String SUFFIX = "data6";
            StructuredName() {
            }
        }
        public static final class StructuredPostal implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CITY = "data7";
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/postal-address_v2";
            public static final String CONTENT_TYPE = "vnd.android.cursor.dir/postal-address_v2";
            public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data/postals");
            public static final String COUNTRY = "data10";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final String FORMATTED_ADDRESS = "data1";
            public static final String NEIGHBORHOOD = "data6";
            public static final String POBOX = "data5";
            public static final String POSTCODE = "data9";
            public static final String REGION = "data8";
            public static final String STREET = "data4";
            public static final int TYPE_HOME = 1;
            public static final int TYPE_OTHER = 3;
            public static final int TYPE_WORK = 2;
            StructuredPostal() {
            }
            public static CharSequence getTypeLabel(android.content.res.Resources p0, int p1, CharSequence p2) {
                if (p1 == TYPE_CUSTOM && !android.text.TextUtils.isEmpty(p2)) {
                    return p2;
                }
                return p0.getText(droiduin.view.PrivateRes.id(p0, "string", typeLabelName(p1)));
            }
            public static int getTypeLabelResource(int p0) {
                return droiduin.view.PrivateRes.id(android.content.res.Resources.getSystem(), "string",
                        typeLabelName(p0));
            }

            /** The framework-res string name of {@code type}'s label (AOSP's table). */
            private static String typeLabelName(int type) {
                return switch (type) {
                    case TYPE_HOME -> "postalTypeHome";
                    case TYPE_WORK -> "postalTypeWork";
                    case TYPE_OTHER -> "postalTypeOther";
                    default -> "postalTypeCustom";
                };
            }
        }
        public static final class Website implements android.provider.ContactsContract.CommonDataKinds.CommonColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/website";
            public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
            public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
            public static final int TYPE_BLOG = 2;
            public static final int TYPE_FTP = 6;
            public static final int TYPE_HOME = 4;
            public static final int TYPE_HOMEPAGE = 1;
            public static final int TYPE_OTHER = 7;
            public static final int TYPE_PROFILE = 3;
            public static final int TYPE_WORK = 5;
            public static final String URL = "data1";
            Website() {
            }
        }
    }
    protected static interface ContactNameColumns {
        public static final String DISPLAY_NAME_ALTERNATIVE = "display_name_alt";
        public static final String DISPLAY_NAME_PRIMARY = "display_name";
        public static final String DISPLAY_NAME_SOURCE = "display_name_source";
        public static final String PHONETIC_NAME = "phonetic_name";
        public static final String PHONETIC_NAME_STYLE = "phonetic_name_style";
        public static final String SORT_KEY_ALTERNATIVE = "sort_key_alt";
        public static final String SORT_KEY_PRIMARY = "sort_key";
    }
    protected static interface ContactOptionsColumns {
        public static final String CUSTOM_RINGTONE = "custom_ringtone";
        @Deprecated public static final String LAST_TIME_CONTACTED = "last_time_contacted";
        public static final String PINNED = "pinned";
        public static final String SEND_TO_VOICEMAIL = "send_to_voicemail";
        public static final String STARRED = "starred";
        @Deprecated public static final String TIMES_CONTACTED = "times_contacted";
    }
    protected static interface ContactStatusColumns {
        public static final String CONTACT_CHAT_CAPABILITY = "contact_chat_capability";
        public static final String CONTACT_PRESENCE = "contact_presence";
        public static final String CONTACT_STATUS = "contact_status";
        public static final String CONTACT_STATUS_ICON = "contact_status_icon";
        public static final String CONTACT_STATUS_LABEL = "contact_status_label";
        public static final String CONTACT_STATUS_RES_PACKAGE = "contact_status_res_package";
        public static final String CONTACT_STATUS_TIMESTAMP = "contact_status_ts";
    }
    public static class Contacts implements android.provider.BaseColumns, android.provider.ContactsContract.ContactNameColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.ContactStatusColumns, android.provider.ContactsContract.ContactsColumns {
        public static final android.net.Uri CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/contacts/filter");
        @Deprecated public static final android.net.Uri CONTENT_FREQUENT_URI = android.net.Uri.parse("content://com.android.contacts/contacts/frequent");
        public static final android.net.Uri CONTENT_GROUP_URI = android.net.Uri.parse("content://com.android.contacts/contacts/group");
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/contact";
        public static final android.net.Uri CONTENT_LOOKUP_URI = android.net.Uri.parse("content://com.android.contacts/contacts/lookup");
        public static final android.net.Uri CONTENT_MULTI_VCARD_URI = android.net.Uri.parse("content://com.android.contacts/contacts/as_multi_vcard");
        public static final android.net.Uri CONTENT_STREQUENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/contacts/strequent/filter");
        public static final android.net.Uri CONTENT_STREQUENT_URI = android.net.Uri.parse("content://com.android.contacts/contacts/strequent");
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/contact";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/contacts");
        public static final String CONTENT_VCARD_TYPE = "text/x-vcard";
        public static final android.net.Uri CONTENT_VCARD_URI = android.net.Uri.parse("content://com.android.contacts/contacts/as_vcard");
        public static final android.net.Uri ENTERPRISE_CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/contacts/filter_enterprise");
        public static final android.net.Uri ENTERPRISE_CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/contacts/enterprise");
        public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
        public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
        public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
        public static final String QUERY_PARAMETER_VCARD_NO_PHOTO = "no_photo";
        Contacts() {
        }
        public static android.net.Uri getLookupUri(android.content.ContentResolver p0, android.net.Uri p1) {
            // The contacts provider is empty: no contact to look up.
            return null;
        }
        public static android.net.Uri getLookupUri(long p0, String p1) {
            if (android.text.TextUtils.isEmpty(p1)) {
                return null;
            }
            return android.content.ContentUris.withAppendedId(
                    android.net.Uri.withAppendedPath(CONTENT_LOOKUP_URI, p1), p0);
        }
        public static boolean isEnterpriseContactId(long p0) {
            return p0 >= 1000000000L && p0 < Profile.MIN_ID;
        }
        public static android.net.Uri lookupContact(android.content.ContentResolver p0, android.net.Uri p1) {
            return null;
        }
        @Deprecated public static void markAsContacted(android.content.ContentResolver p0, long p1) {
            // Contact usage is not recorded.
        }
        public static java.io.InputStream openContactPhotoInputStream(android.content.ContentResolver p0, android.net.Uri p1, boolean p2) {
            return null;
        }
        public static java.io.InputStream openContactPhotoInputStream(android.content.ContentResolver p0, android.net.Uri p1) {
            return null;
        }
        public static final class AggregationSuggestions implements android.provider.BaseColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.ContactStatusColumns, android.provider.ContactsContract.ContactsColumns {
            public static final String CONTENT_DIRECTORY = "suggestions";
            AggregationSuggestions() {
            }
            public static final class Builder {
                public Builder() {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder#<init>()");
                }
                public android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder addNameParameter(String p0) {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder#addNameParameter(java.lang.String)");
                }
                public android.net.Uri build() {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder#build()");
                }
                public android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder setContactId(long p0) {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder#setContactId(long)");
                }
                public android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder setLimit(int p0) {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.Contacts.AggregationSuggestions.Builder#setLimit(int)");
                }
            }
        }
        public static final class Data implements android.provider.BaseColumns, android.provider.ContactsContract.DataColumns {
            public static final String CONTENT_DIRECTORY = "data";
            Data() {
            }
        }
        public static final class Entity implements android.provider.BaseColumns, android.provider.ContactsContract.BaseSyncColumns, android.provider.ContactsContract.ContactNameColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.ContactStatusColumns, android.provider.ContactsContract.ContactsColumns, android.provider.ContactsContract.DataColumns, android.provider.ContactsContract.DataUsageStatColumns, android.provider.ContactsContract.RawContactsColumns, android.provider.ContactsContract.StatusColumns, android.provider.ContactsContract.SyncColumns {
            public static final String CONTENT_DIRECTORY = "entities";
            public static final String DATA_ID = "data_id";
            public static final String RAW_CONTACT_ID = "raw_contact_id";
            Entity() {
            }
        }
        public static final class Photo implements android.provider.BaseColumns, android.provider.ContactsContract.DataColumnsWithJoins {
            public static final String CONTENT_DIRECTORY = "photo";
            public static final String DISPLAY_PHOTO = "display_photo";
            public static final String PHOTO = "data15";
            public static final String PHOTO_FILE_ID = "data14";
            Photo() {
            }
        }
    }
    protected static interface ContactsColumns {
        public static final String CONTACT_LAST_UPDATED_TIMESTAMP = "contact_last_updated_timestamp";
        public static final String DISPLAY_NAME = "display_name";
        public static final String HAS_PHONE_NUMBER = "has_phone_number";
        public static final String IN_DEFAULT_DIRECTORY = "in_default_directory";
        public static final String IN_VISIBLE_GROUP = "in_visible_group";
        public static final String IS_USER_PROFILE = "is_user_profile";
        public static final String LOOKUP_KEY = "lookup";
        public static final String NAME_RAW_CONTACT_ID = "name_raw_contact_id";
        public static final String PHOTO_FILE_ID = "photo_file_id";
        public static final String PHOTO_ID = "photo_id";
        public static final String PHOTO_THUMBNAIL_URI = "photo_thumb_uri";
        public static final String PHOTO_URI = "photo_uri";
    }
    public static final class Data implements android.provider.ContactsContract.DataColumnsWithJoins {
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/data";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/data");
        public static final String EXTRA_ADDRESS_BOOK_INDEX = "android.provider.extra.ADDRESS_BOOK_INDEX";
        public static final String EXTRA_ADDRESS_BOOK_INDEX_COUNTS = "android.provider.extra.ADDRESS_BOOK_INDEX_COUNTS";
        public static final String EXTRA_ADDRESS_BOOK_INDEX_TITLES = "android.provider.extra.ADDRESS_BOOK_INDEX_TITLES";
        public static final String VISIBLE_CONTACTS_ONLY = "visible_contacts_only";
        Data() {
        }
        public static android.net.Uri getContactLookupUri(android.content.ContentResolver p0, android.net.Uri p1) {
            return null;
        }
    }
    protected static interface DataColumns {
        @Deprecated public static final String CARRIER_PRESENCE = "carrier_presence";
        @Deprecated public static final int CARRIER_PRESENCE_VT_CAPABLE = 1;
        public static final String DATA1 = "data1";
        public static final String DATA10 = "data10";
        public static final String DATA11 = "data11";
        public static final String DATA12 = "data12";
        public static final String DATA13 = "data13";
        public static final String DATA14 = "data14";
        public static final String DATA15 = "data15";
        public static final String DATA2 = "data2";
        public static final String DATA3 = "data3";
        public static final String DATA4 = "data4";
        public static final String DATA5 = "data5";
        public static final String DATA6 = "data6";
        public static final String DATA7 = "data7";
        public static final String DATA8 = "data8";
        public static final String DATA9 = "data9";
        public static final String DATA_VERSION = "data_version";
        public static final String IS_PRIMARY = "is_primary";
        public static final String IS_READ_ONLY = "is_read_only";
        public static final String IS_SUPER_PRIMARY = "is_super_primary";
        public static final String MIMETYPE = "mimetype";
        public static final String PREFERRED_PHONE_ACCOUNT_COMPONENT_NAME = "preferred_phone_account_component_name";
        public static final String PREFERRED_PHONE_ACCOUNT_ID = "preferred_phone_account_id";
        public static final String RAW_CONTACT_ID = "raw_contact_id";
        public static final String RES_PACKAGE = "res_package";
        public static final String SYNC1 = "data_sync1";
        public static final String SYNC2 = "data_sync2";
        public static final String SYNC3 = "data_sync3";
        public static final String SYNC4 = "data_sync4";
    }
    protected static interface DataColumnsWithJoins extends android.provider.BaseColumns, android.provider.ContactsContract.ContactNameColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.ContactStatusColumns, android.provider.ContactsContract.ContactsColumns, android.provider.ContactsContract.DataColumns, android.provider.ContactsContract.DataUsageStatColumns, android.provider.ContactsContract.RawContactsColumns, android.provider.ContactsContract.StatusColumns {
    }
    @Deprecated public static final class DataUsageFeedback {
        @Deprecated public static final android.net.Uri DELETE_USAGE_URI = android.net.Uri.parse("content://com.android.contacts/contacts/delete_usage");
        @Deprecated public static final android.net.Uri FEEDBACK_URI = android.net.Uri.parse("content://com.android.contacts/data/usagefeedback");
        @Deprecated public static final String USAGE_TYPE = "type";
        @Deprecated public static final String USAGE_TYPE_CALL = "call";
        @Deprecated public static final String USAGE_TYPE_LONG_TEXT = "long_text";
        @Deprecated public static final String USAGE_TYPE_SHORT_TEXT = "short_text";
        @Deprecated public DataUsageFeedback() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.DataUsageFeedback#<init>()");
        }
    }
    protected static interface DataUsageStatColumns {
        @Deprecated public static final String LAST_TIME_USED = "last_time_used";
        @Deprecated public static final String TIMES_USED = "times_used";
    }
    public static final class DeletedContacts implements android.provider.ContactsContract.DeletedContactsColumns {
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/deleted_contacts");
        public static final long DAYS_KEPT_MILLISECONDS = 2592000000L;
        DeletedContacts() {
        }
    }
    protected static interface DeletedContactsColumns {
        public static final String CONTACT_DELETED_TIMESTAMP = "contact_deleted_timestamp";
        public static final String CONTACT_ID = "contact_id";
    }
    public static final class Directory implements android.provider.BaseColumns {
        public static final String ACCOUNT_NAME = "accountName";
        public static final String ACCOUNT_TYPE = "accountType";
        public static final String CALLER_PACKAGE_PARAM_KEY = "callerPackage";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/contact_directory";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/contact_directories";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/directories");
        public static final long DEFAULT = 0L;
        public static final String DIRECTORY_AUTHORITY = "authority";
        public static final String DISPLAY_NAME = "displayName";
        public static final android.net.Uri ENTERPRISE_CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/directories_enterprise");
        public static final long ENTERPRISE_DEFAULT = 1000000000L;
        public static final long ENTERPRISE_LOCAL_INVISIBLE = 1000000001L;
        public static final String EXPORT_SUPPORT = "exportSupport";
        public static final int EXPORT_SUPPORT_ANY_ACCOUNT = 2;
        public static final int EXPORT_SUPPORT_NONE = 0;
        public static final int EXPORT_SUPPORT_SAME_ACCOUNT_ONLY = 1;
        public static final long LOCAL_INVISIBLE = 1L;
        public static final String PACKAGE_NAME = "packageName";
        public static final String PHOTO_SUPPORT = "photoSupport";
        public static final int PHOTO_SUPPORT_FULL = 3;
        public static final int PHOTO_SUPPORT_FULL_SIZE_ONLY = 2;
        public static final int PHOTO_SUPPORT_NONE = 0;
        public static final int PHOTO_SUPPORT_THUMBNAIL_ONLY = 1;
        public static final String SHORTCUT_SUPPORT = "shortcutSupport";
        public static final int SHORTCUT_SUPPORT_DATA_ITEMS_ONLY = 1;
        public static final int SHORTCUT_SUPPORT_FULL = 2;
        public static final int SHORTCUT_SUPPORT_NONE = 0;
        public static final String TYPE_RESOURCE_ID = "typeResourceId";
        Directory() {
        }
        public static boolean isEnterpriseDirectoryId(long p0) {
            return p0 >= 1000000000L;
        }
        public static boolean isRemoteDirectoryId(long p0) {
            return p0 != DEFAULT && p0 != LOCAL_INVISIBLE && p0 != ENTERPRISE_DEFAULT
                    && p0 != ENTERPRISE_LOCAL_INVISIBLE;
        }
        public static void notifyDirectoryChange(android.content.ContentResolver p0) {
            // There are no directories to refresh.
        }
    }
    public static interface DisplayNameSources {
        public static final int EMAIL = 10;
        public static final int NICKNAME = 35;
        public static final int ORGANIZATION = 30;
        public static final int PHONE = 20;
        public static final int STRUCTURED_NAME = 40;
        public static final int STRUCTURED_PHONETIC_NAME = 37;
        public static final int UNDEFINED = 0;
    }
    public static final class DisplayPhoto {
        public static final android.net.Uri CONTENT_MAX_DIMENSIONS_URI = android.net.Uri.parse("content://com.android.contacts/photo_dimensions");
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/display_photo");
        public static final String DISPLAY_MAX_DIM = "display_max_dim";
        public static final String THUMBNAIL_MAX_DIM = "thumbnail_max_dim";
        DisplayPhoto() {
        }
    }
    public static interface FullNameStyle {
        public static final int CHINESE = 3;
        public static final int CJK = 2;
        public static final int JAPANESE = 4;
        public static final int KOREAN = 5;
        public static final int UNDEFINED = 0;
        public static final int WESTERN = 1;
    }
    public static final class Groups implements android.provider.BaseColumns, android.provider.ContactsContract.GroupsColumns, android.provider.ContactsContract.SyncColumns {
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/group";
        public static final android.net.Uri CONTENT_SUMMARY_URI = android.net.Uri.parse("content://com.android.contacts/groups_summary");
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/group";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/groups");
        Groups() {
        }
        public static android.content.EntityIterator newEntityIterator(android.database.Cursor p0) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.Groups#newEntityIterator(android.database.Cursor)");
        }
    }
    protected static interface GroupsColumns {
        public static final String AUTO_ADD = "auto_add";
        public static final String DATA_SET = "data_set";
        public static final String DELETED = "deleted";
        public static final String FAVORITES = "favorites";
        public static final String GROUP_IS_READ_ONLY = "group_is_read_only";
        public static final String GROUP_VISIBLE = "group_visible";
        public static final String NOTES = "notes";
        public static final String RES_PACKAGE = "res_package";
        public static final String SHOULD_SYNC = "should_sync";
        public static final String SUMMARY_COUNT = "summ_count";
        public static final String SUMMARY_WITH_PHONES = "summ_phones";
        public static final String SYSTEM_ID = "system_id";
        public static final String TITLE = "title";
        public static final String TITLE_RES = "title_res";
    }
    public static final class Intents {
        public static final String ACTION_VOICE_SEND_MESSAGE_TO_CONTACTS = "android.provider.action.VOICE_SEND_MESSAGE_TO_CONTACTS";
        public static final String ATTACH_IMAGE = "com.android.contacts.action.ATTACH_IMAGE";
        public static final String CONTACTS_DATABASE_CREATED = "android.provider.Contacts.DATABASE_CREATED";
        public static final String EXTRA_CREATE_DESCRIPTION = "com.android.contacts.action.CREATE_DESCRIPTION";
        public static final String EXTRA_FORCE_CREATE = "com.android.contacts.action.FORCE_CREATE";
        public static final String EXTRA_RECIPIENT_CONTACT_CHAT_ID = "android.provider.extra.RECIPIENT_CONTACT_CHAT_ID";
        public static final String EXTRA_RECIPIENT_CONTACT_NAME = "android.provider.extra.RECIPIENT_CONTACT_NAME";
        public static final String EXTRA_RECIPIENT_CONTACT_URI = "android.provider.extra.RECIPIENT_CONTACT_URI";
        public static final String INVITE_CONTACT = "com.android.contacts.action.INVITE_CONTACT";
        public static final String METADATA_ACCOUNT_TYPE = "android.provider.account_type";
        public static final String METADATA_MIMETYPE = "android.provider.mimetype";
        public static final String SEARCH_SUGGESTION_CLICKED = "android.provider.Contacts.SEARCH_SUGGESTION_CLICKED";
        public static final String SEARCH_SUGGESTION_CREATE_CONTACT_CLICKED = "android.provider.Contacts.SEARCH_SUGGESTION_CREATE_CONTACT_CLICKED";
        public static final String SEARCH_SUGGESTION_DIAL_NUMBER_CLICKED = "android.provider.Contacts.SEARCH_SUGGESTION_DIAL_NUMBER_CLICKED";
        public static final String SHOW_OR_CREATE_CONTACT = "com.android.contacts.action.SHOW_OR_CREATE_CONTACT";
        public Intents() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.Intents#<init>()");
        }
        public static final class Insert {
            public static final String ACTION = "android.intent.action.INSERT";
            public static final String COMPANY = "company";
            public static final String DATA = "data";
            public static final String EMAIL = "email";
            public static final String EMAIL_ISPRIMARY = "email_isprimary";
            public static final String EMAIL_TYPE = "email_type";
            public static final String EXTRA_ACCOUNT = "android.provider.extra.ACCOUNT";
            public static final String EXTRA_DATA_SET = "android.provider.extra.DATA_SET";
            public static final String FULL_MODE = "full_mode";
            public static final String IM_HANDLE = "im_handle";
            public static final String IM_ISPRIMARY = "im_isprimary";
            public static final String IM_PROTOCOL = "im_protocol";
            public static final String JOB_TITLE = "job_title";
            public static final String NAME = "name";
            public static final String NOTES = "notes";
            public static final String PHONE = "phone";
            public static final String PHONETIC_NAME = "phonetic_name";
            public static final String PHONE_ISPRIMARY = "phone_isprimary";
            public static final String PHONE_TYPE = "phone_type";
            public static final String POSTAL = "postal";
            public static final String POSTAL_ISPRIMARY = "postal_isprimary";
            public static final String POSTAL_TYPE = "postal_type";
            public static final String SECONDARY_EMAIL = "secondary_email";
            public static final String SECONDARY_EMAIL_TYPE = "secondary_email_type";
            public static final String SECONDARY_PHONE = "secondary_phone";
            public static final String SECONDARY_PHONE_TYPE = "secondary_phone_type";
            public static final String TERTIARY_EMAIL = "tertiary_email";
            public static final String TERTIARY_EMAIL_TYPE = "tertiary_email_type";
            public static final String TERTIARY_PHONE = "tertiary_phone";
            public static final String TERTIARY_PHONE_TYPE = "tertiary_phone_type";
            public Insert() {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.Intents.Insert#<init>()");
            }
        }
    }
    public static final class PhoneLookup implements android.provider.BaseColumns, android.provider.ContactsContract.ContactNameColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.ContactsColumns, android.provider.ContactsContract.PhoneLookupColumns {
        public static final android.net.Uri CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/phone_lookup");
        public static final android.net.Uri ENTERPRISE_CONTENT_FILTER_URI = android.net.Uri.parse("content://com.android.contacts/phone_lookup_enterprise");
        public static final String QUERY_PARAMETER_SIP_ADDRESS = "sip";
        PhoneLookup() {
        }
    }
    protected static interface PhoneLookupColumns {
        public static final String CONTACT_ID = "contact_id";
        public static final String DATA_ID = "data_id";
        public static final String LABEL = "label";
        public static final String NORMALIZED_NUMBER = "normalized_number";
        public static final String NUMBER = "number";
        public static final String TYPE = "type";
    }
    public static interface PhoneticNameStyle {
        public static final int JAPANESE = 4;
        public static final int KOREAN = 5;
        public static final int PINYIN = 3;
        public static final int UNDEFINED = 0;
    }
    public static final class PinnedPositions {
        public static final int DEMOTED = -1;
        public static final int UNPINNED = 0;
        public PinnedPositions() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.PinnedPositions#<init>()");
        }
        public static void pin(android.content.ContentResolver p0, long p1, int p2) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.PinnedPositions#pin(android.content.ContentResolver,long,int)");
        }
        public static void undemote(android.content.ContentResolver p0, long p1) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.PinnedPositions#undemote(android.content.ContentResolver,long)");
        }
    }
    @Deprecated public static final class Presence extends android.provider.ContactsContract.StatusUpdates {
        @Deprecated public Presence() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.Presence#<init>()");
        }
    }
    protected static interface PresenceColumns {
        public static final String CUSTOM_PROTOCOL = "custom_protocol";
        public static final String DATA_ID = "presence_data_id";
        public static final String IM_ACCOUNT = "im_account";
        public static final String IM_HANDLE = "im_handle";
        public static final String PROTOCOL = "protocol";
    }
    public static final class Profile implements android.provider.BaseColumns, android.provider.ContactsContract.ContactNameColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.ContactStatusColumns, android.provider.ContactsContract.ContactsColumns {
        public static final android.net.Uri CONTENT_RAW_CONTACTS_URI = android.net.Uri.parse("content://com.android.contacts/profile/raw_contacts");
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/profile");
        public static final android.net.Uri CONTENT_VCARD_URI = android.net.Uri.parse("content://com.android.contacts/profile/as_vcard");
        public static final long MIN_ID = 9223372034707292160L;
        Profile() {
        }
    }
    public static final class ProfileSyncState implements android.provider.SyncStateContract.Columns {
        public static final String CONTENT_DIRECTORY = "syncstate";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/profile/syncstate");
        ProfileSyncState() {
        }
        public static byte[] get(android.content.ContentProviderClient p0, android.accounts.Account p1) throws android.os.RemoteException {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.ProfileSyncState#get(android.content.ContentProviderClient,android.accounts.Account)");
        }
        public static android.util.Pair<android.net.Uri, byte[]> getWithUri(android.content.ContentProviderClient p0, android.accounts.Account p1) throws android.os.RemoteException {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.ProfileSyncState#getWithUri(android.content.ContentProviderClient,android.accounts.Account)");
        }
        public static android.content.ContentProviderOperation newSetOperation(android.accounts.Account p0, byte[] p1) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.ProfileSyncState#newSetOperation(android.accounts.Account,byte[])");
        }
        public static void set(android.content.ContentProviderClient p0, android.accounts.Account p1, byte[] p2) throws android.os.RemoteException {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.ProfileSyncState#set(android.content.ContentProviderClient,android.accounts.Account,byte[])");
        }
    }
    public static final class ProviderStatus {
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/provider_status";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/provider_status");
        public static final String DATABASE_CREATION_TIMESTAMP = "database_creation_timestamp";
        public static final String STATUS = "status";
        public static final int STATUS_BUSY = 1;
        public static final int STATUS_EMPTY = 2;
        public static final int STATUS_NORMAL = 0;
        ProviderStatus() {
        }
    }
    public static final class QuickContact {
        public static final String ACTION_QUICK_CONTACT = "android.provider.action.QUICK_CONTACT";
        public static final String EXTRA_EXCLUDE_MIMES = "android.provider.extra.EXCLUDE_MIMES";
        public static final String EXTRA_MODE = "android.provider.extra.MODE";
        public static final String EXTRA_PRIORITIZED_MIMETYPE = "android.provider.extra.PRIORITIZED_MIMETYPE";
        public static final int MODE_LARGE = 3;
        public static final int MODE_MEDIUM = 2;
        public static final int MODE_SMALL = 1;
        public QuickContact() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.QuickContact#<init>()");
        }
        public static void showQuickContact(android.content.Context p0, android.view.View p1, android.net.Uri p2, int p3, String[] p4) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.QuickContact#showQuickContact(android.content.Context,android.view.View,android.net.Uri,int,java.lang.String[])");
        }
        public static void showQuickContact(android.content.Context p0, android.graphics.Rect p1, android.net.Uri p2, int p3, String[] p4) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.QuickContact#showQuickContact(android.content.Context,android.graphics.Rect,android.net.Uri,int,java.lang.String[])");
        }
        public static void showQuickContact(android.content.Context p0, android.view.View p1, android.net.Uri p2, String[] p3, String p4) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.QuickContact#showQuickContact(android.content.Context,android.view.View,android.net.Uri,java.lang.String[],java.lang.String)");
        }
        public static void showQuickContact(android.content.Context p0, android.graphics.Rect p1, android.net.Uri p2, String[] p3, String p4) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.QuickContact#showQuickContact(android.content.Context,android.graphics.Rect,android.net.Uri,java.lang.String[],java.lang.String)");
        }
    }
    public static final class RawContacts implements android.provider.BaseColumns, android.provider.ContactsContract.ContactNameColumns, android.provider.ContactsContract.ContactOptionsColumns, android.provider.ContactsContract.RawContactsColumns, android.provider.ContactsContract.SyncColumns {
        public static final int AGGREGATION_MODE_DEFAULT = 0;
        public static final int AGGREGATION_MODE_DISABLED = 3;
        @Deprecated public static final int AGGREGATION_MODE_IMMEDIATE = 1;
        public static final int AGGREGATION_MODE_SUSPENDED = 2;
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/raw_contact";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/raw_contact";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/raw_contacts");
        RawContacts() {
        }
        public static android.net.Uri getContactLookupUri(android.content.ContentResolver p0, android.net.Uri p1) {
            return null;
        }
        public static String getLocalAccountName(android.content.Context p0) {
            return null;
        }
        public static String getLocalAccountType(android.content.Context p0) {
            return null;
        }
        public static android.content.EntityIterator newEntityIterator(android.database.Cursor p0) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts#newEntityIterator(android.database.Cursor)");
        }
        public static final class Data implements android.provider.BaseColumns, android.provider.ContactsContract.DataColumns {
            public static final String CONTENT_DIRECTORY = "data";
            Data() {
            }
        }
        public static final class DefaultAccount {
            public static final String ACTION_MOVE_CONTACTS_TO_DEFAULT_ACCOUNT = "android.provider.action.MOVE_CONTACTS_TO_DEFAULT_ACCOUNT";
            DefaultAccount() {
            }
            public static android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState getDefaultAccountForNewContacts(android.content.ContentResolver p0) {
                throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount#getDefaultAccountForNewContacts(android.content.ContentResolver)");
            }
            public static final class DefaultAccountAndState {
                public static final int DEFAULT_ACCOUNT_STATE_CLOUD = 3;
                public static final int DEFAULT_ACCOUNT_STATE_LOCAL = 2;
                public static final int DEFAULT_ACCOUNT_STATE_NOT_SET = 1;
                public static final int DEFAULT_ACCOUNT_STATE_SIM = 4;
                DefaultAccountAndState() {
                }
                public android.accounts.Account getAccount() {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState#getAccount()");
                }
                public int getState() {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState#getState()");
                }
                public static android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState ofCloud(android.accounts.Account p0) {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState#ofCloud(android.accounts.Account)");
                }
                public static android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState ofLocal() {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState#ofLocal()");
                }
                public static android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState ofNotSet() {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState#ofNotSet()");
                }
                public static android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState ofSim(android.accounts.Account p0) {
                    throw new droiduin.NotImplemented("android.provider.ContactsContract.RawContacts.DefaultAccount.DefaultAccountAndState#ofSim(android.accounts.Account)");
                }
            }
        }
        public static final class DisplayPhoto {
            public static final String CONTENT_DIRECTORY = "display_photo";
            DisplayPhoto() {
            }
        }
        public static final class Entity implements android.provider.BaseColumns, android.provider.ContactsContract.DataColumns {
            public static final String CONTENT_DIRECTORY = "entity";
            public static final String DATA_ID = "data_id";
            Entity() {
            }
        }
    }
    protected static interface RawContactsColumns {
        public static final String ACCOUNT_TYPE_AND_DATA_SET = "account_type_and_data_set";
        public static final String AGGREGATION_MODE = "aggregation_mode";
        public static final String BACKUP_ID = "backup_id";
        public static final String CONTACT_ID = "contact_id";
        public static final String DATA_SET = "data_set";
        public static final String DELETED = "deleted";
        @Deprecated public static final String METADATA_DIRTY = "metadata_dirty";
        public static final String RAW_CONTACT_IS_READ_ONLY = "raw_contact_is_read_only";
        public static final String RAW_CONTACT_IS_USER_PROFILE = "raw_contact_is_user_profile";
    }
    public static final class RawContactsEntity implements android.provider.BaseColumns, android.provider.ContactsContract.DataColumns, android.provider.ContactsContract.RawContactsColumns {
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/raw_contact_entity";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/raw_contact_entities");
        public static final String DATA_ID = "data_id";
        public static final android.net.Uri PROFILE_CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/profile/raw_contact_entities");
        RawContactsEntity() {
        }
    }
    public static class SearchSnippets {
        public static final String DEFERRED_SNIPPETING_KEY = "deferred_snippeting";
        public static final String SNIPPET = "snippet";
        public SearchSnippets() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SearchSnippets#<init>()");
        }
    }
    public static final class Settings implements android.provider.ContactsContract.SettingsColumns {
        public static final String ACTION_SET_DEFAULT_ACCOUNT = "android.provider.action.SET_DEFAULT_ACCOUNT";
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/setting";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/setting";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/settings");
        Settings() {
        }
        @Deprecated public static android.accounts.Account getDefaultAccount(android.content.ContentResolver p0) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.Settings#getDefaultAccount(android.content.ContentResolver)");
        }
    }
    protected static interface SettingsColumns {
        public static final String ACCOUNT_NAME = "account_name";
        public static final String ACCOUNT_TYPE = "account_type";
        public static final String ANY_UNSYNCED = "any_unsynced";
        public static final String DATA_SET = "data_set";
        public static final String SHOULD_SYNC = "should_sync";
        public static final String UNGROUPED_COUNT = "summ_count";
        public static final String UNGROUPED_VISIBLE = "ungrouped_visible";
        public static final String UNGROUPED_WITH_PHONES = "summ_phones";
    }
    public static final class SimAccount implements android.os.Parcelable {
        public static final int ADN_EF_TYPE = 1;
        public static final android.os.Parcelable.Creator<android.provider.ContactsContract.SimAccount> CREATOR = null;
        public static final int FDN_EF_TYPE = 2;
        public static final int SDN_EF_TYPE = 3;
        public static final int UNKNOWN_EF_TYPE = 0;
        SimAccount() {
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SimAccount#describeContents()");
        }
        public String getAccountName() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SimAccount#getAccountName()");
        }
        public String getAccountType() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SimAccount#getAccountType()");
        }
        public int getEfType() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SimAccount#getEfType()");
        }
        public int getSimSlotIndex() {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SimAccount#getSimSlotIndex()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SimAccount#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static final class SimContacts {
        public static final String ACTION_SIM_ACCOUNTS_CHANGED = "android.provider.action.SIM_ACCOUNTS_CHANGED";
        SimContacts() {
        }
        public static java.util.List<android.provider.ContactsContract.SimAccount> getSimAccounts(android.content.ContentResolver p0) {
            return java.util.Collections.emptyList();
        }
    }
    protected static interface StatusColumns {
        public static final int AVAILABLE = 5;
        public static final int AWAY = 2;
        public static final int CAPABILITY_HAS_CAMERA = 4;
        public static final int CAPABILITY_HAS_VIDEO = 2;
        public static final int CAPABILITY_HAS_VOICE = 1;
        public static final String CHAT_CAPABILITY = "chat_capability";
        public static final int DO_NOT_DISTURB = 4;
        public static final int IDLE = 3;
        public static final int INVISIBLE = 1;
        public static final int OFFLINE = 0;
        public static final String PRESENCE = "mode";
        @Deprecated public static final String PRESENCE_CUSTOM_STATUS = "status";
        @Deprecated public static final String PRESENCE_STATUS = "mode";
        public static final String STATUS = "status";
        public static final String STATUS_ICON = "status_icon";
        public static final String STATUS_LABEL = "status_label";
        public static final String STATUS_RES_PACKAGE = "status_res_package";
        public static final String STATUS_TIMESTAMP = "status_ts";
    }
    public static class StatusUpdates implements android.provider.ContactsContract.PresenceColumns, android.provider.ContactsContract.StatusColumns {
        public static final String CONTENT_ITEM_TYPE = "vnd.android.cursor.item/status-update";
        public static final String CONTENT_TYPE = "vnd.android.cursor.dir/status-update";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/status_updates");
        public static final android.net.Uri PROFILE_CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/profile/status_updates");
        StatusUpdates() {
        }
        public static final int getPresenceIconResourceId(int p0) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.StatusUpdates#getPresenceIconResourceId(int)");
        }
        public static final int getPresencePrecedence(int p0) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.StatusUpdates#getPresencePrecedence(int)");
        }
    }
    protected static interface SyncColumns extends android.provider.ContactsContract.BaseSyncColumns {
        public static final String ACCOUNT_NAME = "account_name";
        public static final String ACCOUNT_TYPE = "account_type";
        public static final String DIRTY = "dirty";
        public static final String SOURCE_ID = "sourceid";
        public static final String VERSION = "version";
    }
    public static final class SyncState implements android.provider.SyncStateContract.Columns {
        public static final String CONTENT_DIRECTORY = "syncstate";
        public static final android.net.Uri CONTENT_URI = android.net.Uri.parse("content://com.android.contacts/syncstate");
        SyncState() {
        }
        public static byte[] get(android.content.ContentProviderClient p0, android.accounts.Account p1) throws android.os.RemoteException {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SyncState#get(android.content.ContentProviderClient,android.accounts.Account)");
        }
        public static android.util.Pair<android.net.Uri, byte[]> getWithUri(android.content.ContentProviderClient p0, android.accounts.Account p1) throws android.os.RemoteException {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SyncState#getWithUri(android.content.ContentProviderClient,android.accounts.Account)");
        }
        public static android.content.ContentProviderOperation newSetOperation(android.accounts.Account p0, byte[] p1) {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SyncState#newSetOperation(android.accounts.Account,byte[])");
        }
        public static void set(android.content.ContentProviderClient p0, android.accounts.Account p1, byte[] p2) throws android.os.RemoteException {
            throw new droiduin.NotImplemented("android.provider.ContactsContract.SyncState#set(android.content.ContentProviderClient,android.accounts.Account,byte[])");
        }
    }
}
