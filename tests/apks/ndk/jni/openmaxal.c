// OpenMAX AL (libOpenMAXAL.so) for the ndk test app: the engine's object model as on Android,
// where it is OpenSL ES's engine (one per process, shared by slCreateEngine). Creates and
// realizes an engine, creates an output mix, asks for a media player (unsupported here) and
// destroys everything. No NDK headers: the declarations from <OMXAL/OpenMAXAL.h> used here are
// spelled out.

typedef unsigned long size_t;
typedef unsigned XAresult;
typedef const void *XAInterfaceID;
int snprintf(char *, size_t, const char *, ...);

struct XAObject;
typedef const struct XAObject *const *XAObjectItf;
struct XAObject {
    XAresult (*Realize)(XAObjectItf, unsigned);
    void *Resume;
    XAresult (*GetState)(XAObjectItf, unsigned *);
    XAresult (*GetInterface)(XAObjectItf, XAInterfaceID, void *);
    void *RegisterCallback, *AbortAsyncOperation;
    void (*Destroy)(XAObjectItf);
    void *rest[3];
};
struct XAEngine;
typedef const struct XAEngine *const *XAEngineItf;
struct XAEngine {
    void *CreateCameraDevice, *CreateRadioDevice, *CreateLEDDevice, *CreateVibraDevice;
    XAresult (*CreateMediaPlayer)(XAEngineItf, XAObjectItf *, void *, void *, void *, void *, void *,
                                  void *, unsigned, const XAInterfaceID *, const unsigned *);
    void *CreateMediaRecorder;
    XAresult (*CreateOutputMix)(XAEngineItf, XAObjectItf *, unsigned, const XAInterfaceID *,
                                const unsigned *);
    void *CreateMetadataExtractor, *CreateExtensionObject, *GetImplementationInfo;
    XAresult (*QuerySupportedProfiles)(XAEngineItf, short *);
    void *QueryNumSupportedInterfaces, *QuerySupportedInterfaces, *QueryNumSupportedExtensions;
    XAresult (*QuerySupportedExtension)(XAEngineItf, unsigned, char *, short *);
    void *rest[3];
};
extern const XAInterfaceID XA_IID_ENGINE, XA_IID_NULL;
extern const XAInterfaceID SL_IID_NULL;
XAresult xaCreateEngine(XAObjectItf *engine, unsigned n_options, const void *options, unsigned n,
                        const XAInterfaceID *ids, const unsigned *required);
XAresult xaQueryNumSupportedEngineInterfaces(unsigned *count);
XAresult slCreateEngine(XAObjectItf *engine, unsigned n_options, const void *options, unsigned n,
                        const XAInterfaceID *ids, const unsigned *required);

typedef const struct JNINativeInterface *JNIEnv;
struct JNINativeInterface { void *slot[300]; };
static void *new_string(JNIEnv *env, const char *s) {
    return ((void *(*)(JNIEnv *, const char *))(*env)->slot[167])(env, s);
}

void *Java_com_example_ndk_MainActivity_omxal(JNIEnv *env, void *cls) {
    char out[192];
    XAObjectItf engine, again, mix, player = (XAObjectItf)1;
    XAEngineItf eng;
    const XAInterfaceID ids[] = {XA_IID_ENGINE};
    const unsigned req[] = {1};
    XAresult created = xaCreateEngine(&engine, 0, 0, 1, ids, req);
    if (created) {
        snprintf(out, sizeof out, "xaCreateEngine failed: %u", created);
        return new_string(env, out);
    }
    unsigned state = 0, count = 0;
    XAresult early = (*engine)->GetInterface(engine, XA_IID_ENGINE, &eng);
    XAresult realize = (*engine)->Realize(engine, 0);
    XAresult redundant = (*engine)->Realize(engine, 0);
    (*engine)->GetState(engine, &state);
    XAresult got = (*engine)->GetInterface(engine, XA_IID_ENGINE, &eng);
    // The OpenSL ES engine is the same object; a redundant Realize succeeds while shared.
    slCreateEngine(&again, 0, 0, 0, 0, 0);
    XAresult shared_realize = (*again)->Realize(again, 0);
    XAresult mixed = (*eng)->CreateOutputMix(eng, &mix, 0, 0, 0);
    XAresult mix_realize = mixed ? mixed : (*mix)->Realize(mix, 0);
    XAresult played = (*eng)->CreateMediaPlayer(eng, &player, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    short profiles = -1, len;
    (*eng)->QuerySupportedProfiles(eng, &profiles);
    xaQueryNumSupportedEngineInterfaces(&count);
    char ext[32];
    len = sizeof ext;
    XAresult extension = (*eng)->QuerySupportedExtension(eng, 0, ext, &len);
    if (!mixed) (*mix)->Destroy(mix);
    (*again)->Destroy(again);
    // Still held by the first creation.
    XAresult after = (*engine)->GetState(engine, &count) ? 99 : 0;
    xaQueryNumSupportedEngineInterfaces(&count);
    (*engine)->Destroy(engine);
    snprintf(out, sizeof out,
             "engine early %u realize %u again %u state %u get %u shared %d %u mix %u %u player %u %s "
             "profiles %d interfaces %u extension %u %s null %d after %u",
             early, realize, redundant, state, got, again == engine, shared_realize, mixed, mix_realize,
             played, player ? "set" : "null", profiles, count, extension, ext, XA_IID_NULL == SL_IID_NULL,
             after);
    return new_string(env, out);
}
