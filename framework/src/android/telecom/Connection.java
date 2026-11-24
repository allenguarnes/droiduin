/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/telecomm/java/android/telecom/Connection.java @ android-15.0.0_r36
package android.telecom;

/**
 * A call's state as its ConnectionService keeps it. No Telecom service runs, so nothing listens:
 * state, address, capabilities and extras are kept for the app's own reads, and the on*
 * callbacks are never invoked by the system. Video providers and RTT are not supported.
 */
public abstract class Connection extends android.telecom.Conferenceable {
    public static final int AUDIO_CODEC_AMR = 1;
    public static final int AUDIO_CODEC_AMR_WB = 2;
    public static final int AUDIO_CODEC_EVRC = 4;
    public static final int AUDIO_CODEC_EVRC_B = 5;
    public static final int AUDIO_CODEC_EVRC_NW = 7;
    public static final int AUDIO_CODEC_EVRC_WB = 6;
    public static final int AUDIO_CODEC_EVS_FB = 20;
    public static final int AUDIO_CODEC_EVS_NB = 17;
    public static final int AUDIO_CODEC_EVS_SWB = 19;
    public static final int AUDIO_CODEC_EVS_WB = 18;
    public static final int AUDIO_CODEC_G711A = 13;
    public static final int AUDIO_CODEC_G711AB = 15;
    public static final int AUDIO_CODEC_G711U = 11;
    public static final int AUDIO_CODEC_G722 = 14;
    public static final int AUDIO_CODEC_G723 = 12;
    public static final int AUDIO_CODEC_G729 = 16;
    public static final int AUDIO_CODEC_GSM_EFR = 8;
    public static final int AUDIO_CODEC_GSM_FR = 9;
    public static final int AUDIO_CODEC_GSM_HR = 10;
    public static final int AUDIO_CODEC_NONE = 0;
    public static final int AUDIO_CODEC_QCELP13K = 3;
    public static final int CAPABILITY_ADD_PARTICIPANT = 67108864;
    public static final int CAPABILITY_CANNOT_DOWNGRADE_VIDEO_TO_AUDIO = 8388608;
    public static final int CAPABILITY_CAN_PAUSE_VIDEO = 1048576;
    public static final int CAPABILITY_CAN_PULL_CALL = 16777216;
    public static final int CAPABILITY_CAN_SEND_RESPONSE_VIA_CONNECTION = 4194304;
    @Deprecated public static final int CAPABILITY_CAN_UPGRADE_TO_VIDEO = 524288;
    public static final int CAPABILITY_DISCONNECT_FROM_CONFERENCE = 8192;
    public static final int CAPABILITY_HOLD = 1;
    public static final int CAPABILITY_MANAGE_CONFERENCE = 128;
    public static final int CAPABILITY_MERGE_CONFERENCE = 4;
    public static final int CAPABILITY_MUTE = 64;
    public static final int CAPABILITY_REMOTE_PARTY_SUPPORTS_RTT = 536870912;
    public static final int CAPABILITY_RESPOND_VIA_TEXT = 32;
    public static final int CAPABILITY_SEPARATE_FROM_CONFERENCE = 4096;
    public static final int CAPABILITY_SUPPORTS_VT_LOCAL_BIDIRECTIONAL = 768;
    public static final int CAPABILITY_SUPPORTS_VT_LOCAL_RX = 256;
    public static final int CAPABILITY_SUPPORTS_VT_LOCAL_TX = 512;
    public static final int CAPABILITY_SUPPORTS_VT_REMOTE_BIDIRECTIONAL = 3072;
    public static final int CAPABILITY_SUPPORTS_VT_REMOTE_RX = 1024;
    public static final int CAPABILITY_SUPPORTS_VT_REMOTE_TX = 2048;
    public static final int CAPABILITY_SUPPORT_DEFLECT = 33554432;
    public static final int CAPABILITY_SUPPORT_HOLD = 2;
    public static final int CAPABILITY_SWAP_CONFERENCE = 8;
    public static final String EVENT_CALL_HOLD_FAILED = "android.telecom.event.CALL_HOLD_FAILED";
    public static final String EVENT_CALL_MERGE_FAILED = "android.telecom.event.CALL_MERGE_FAILED";
    public static final String EVENT_CALL_PULL_FAILED = "android.telecom.event.CALL_PULL_FAILED";
    public static final String EVENT_CALL_REMOTELY_HELD = "android.telecom.event.CALL_REMOTELY_HELD";
    public static final String EVENT_CALL_REMOTELY_UNHELD = "android.telecom.event.CALL_REMOTELY_UNHELD";
    public static final String EVENT_CALL_SWITCH_FAILED = "android.telecom.event.CALL_SWITCH_FAILED";
    public static final String EVENT_MERGE_COMPLETE = "android.telecom.event.MERGE_COMPLETE";
    public static final String EVENT_MERGE_START = "android.telecom.event.MERGE_START";
    public static final String EVENT_ON_HOLD_TONE_END = "android.telecom.event.ON_HOLD_TONE_END";
    public static final String EVENT_ON_HOLD_TONE_START = "android.telecom.event.ON_HOLD_TONE_START";
    public static final String EVENT_RTT_AUDIO_INDICATION_CHANGED = "android.telecom.event.RTT_AUDIO_INDICATION_CHANGED";
    public static final String EXTRA_ANSWERING_DROPS_FG_CALL = "android.telecom.extra.ANSWERING_DROPS_FG_CALL";
    public static final String EXTRA_ANSWERING_DROPS_FG_CALL_APP_NAME = "android.telecom.extra.ANSWERING_DROPS_FG_CALL_APP_NAME";
    public static final String EXTRA_AUDIO_CODEC = "android.telecom.extra.AUDIO_CODEC";
    public static final String EXTRA_AUDIO_CODEC_BANDWIDTH_KHZ = "android.telecom.extra.AUDIO_CODEC_BANDWIDTH_KHZ";
    public static final String EXTRA_AUDIO_CODEC_BITRATE_KBPS = "android.telecom.extra.AUDIO_CODEC_BITRATE_KBPS";
    public static final String EXTRA_CALL_SUBJECT = "android.telecom.extra.CALL_SUBJECT";
    public static final String EXTRA_CHILD_ADDRESS = "android.telecom.extra.CHILD_ADDRESS";
    public static final String EXTRA_IS_RTT_AUDIO_PRESENT = "android.telecom.extra.IS_RTT_AUDIO_PRESENT";
    public static final String EXTRA_LAST_FORWARDED_NUMBER = "android.telecom.extra.LAST_FORWARDED_NUMBER";
    public static final String EXTRA_LAST_KNOWN_CELL_IDENTITY = "android.telecom.extra.LAST_KNOWN_CELL_IDENTITY";
    public static final String EXTRA_SIP_INVITE = "android.telecom.extra.SIP_INVITE";
    public static final int PROPERTY_ASSISTED_DIALING = 512;
    public static final int PROPERTY_CROSS_SIM = 8192;
    public static final int PROPERTY_HAS_CDMA_VOICE_PRIVACY = 32;
    public static final int PROPERTY_HIGH_DEF_AUDIO = 4;
    public static final int PROPERTY_IS_ADHOC_CONFERENCE = 4096;
    public static final int PROPERTY_IS_EXTERNAL_CALL = 16;
    public static final int PROPERTY_IS_RTT = 256;
    public static final int PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL = 1024;
    public static final int PROPERTY_SELF_MANAGED = 128;
    public static final int PROPERTY_WIFI = 8;
    public static final int STATE_ACTIVE = 4;
    public static final int STATE_DIALING = 3;
    public static final int STATE_DISCONNECTED = 6;
    public static final int STATE_HOLDING = 5;
    public static final int STATE_INITIALIZING = 0;
    public static final int STATE_NEW = 1;
    public static final int STATE_PULLING_CALL = 7;
    public static final int STATE_RINGING = 2;
    public static final int VERIFICATION_STATUS_FAILED = 2;
    public static final int VERIFICATION_STATUS_NOT_VERIFIED = 0;
    public static final int VERIFICATION_STATUS_PASSED = 1;
    private final Object mExtrasLock = new Object();
    private final java.util.List<android.telecom.Conferenceable> mConferenceables =
            new java.util.ArrayList<>();
    private int mState = STATE_NEW;
    private android.net.Uri mAddress;
    private int mAddressPresentation;
    private String mCallerDisplayName;
    private int mCallerDisplayNamePresentation;
    private int mCallerNumberVerificationStatus;
    private boolean mRingbackRequested;
    private int mConnectionCapabilities;
    private int mConnectionProperties;
    private int mVideoState;
    private boolean mAudioModeIsVoip;
    private android.telecom.StatusHints mStatusHints;
    private android.telecom.DisconnectCause mDisconnectCause;
    private android.os.Bundle mExtras;
    private java.util.Set<String> mPreviousExtraKeys;
    private android.telecom.Connection.VideoProvider mVideoProvider;

    public Connection() {
    }

    /** Overridden by the failure connections, which are immutable. */
    void checkImmutable() {
    }

    private void setState(int state) {
        checkImmutable();
        if (mState == STATE_DISCONNECTED && mState != state) {
            return;
        }
        if (mState != state) {
            mState = state;
            onStateChanged(state);
        }
    }

    private static final class FailureSignalingConnection extends Connection {
        private boolean mImmutable;

        FailureSignalingConnection(android.telecom.DisconnectCause disconnectCause) {
            setDisconnected(disconnectCause);
            mImmutable = true;
        }

        @Override
        void checkImmutable() {
            if (mImmutable) {
                throw new UnsupportedOperationException("Connection is immutable");
            }
        }
    }
    public static String capabilitiesToString(int p0) {
        throw new droiduin.NotImplemented("android.telecom.Connection#capabilitiesToString(int)");
    }
    public static android.telecom.Connection createCanceledConnection() {
        return new FailureSignalingConnection(new android.telecom.DisconnectCause(android.telecom.DisconnectCause.CANCELED));
    }
    public static android.telecom.Connection createFailedConnection(android.telecom.DisconnectCause p0) {
        return new FailureSignalingConnection(p0);
    }
    public final void destroy() {
        // Nothing to release: no Telecom service holds this connection.
    }
    public final android.net.Uri getAddress() {
        return mAddress;
    }
    public final int getAddressPresentation() {
        return mAddressPresentation;
    }
    public final boolean getAudioModeIsVoip() {
        return mAudioModeIsVoip;
    }
    @Deprecated public final android.telecom.CallAudioState getCallAudioState() {
        // Telecom reports the audio state; there is none.
        return null;
    }
    public final String getCallerDisplayName() {
        return mCallerDisplayName;
    }
    public final int getCallerDisplayNamePresentation() {
        return mCallerDisplayNamePresentation;
    }
    public final int getCallerNumberVerificationStatus() {
        return mCallerNumberVerificationStatus;
    }
    public final android.telecom.Conference getConference() {
        return null;
    }
    public final java.util.List<android.telecom.Conferenceable> getConferenceables() {
        return java.util.Collections.unmodifiableList(mConferenceables);
    }
    public final int getConnectionCapabilities() {
        return mConnectionCapabilities;
    }
    public final int getConnectionProperties() {
        return mConnectionProperties;
    }
    public final android.telecom.CallEndpoint getCurrentCallEndpoint() {
        return null;
    }
    public final android.telecom.DisconnectCause getDisconnectCause() {
        return mDisconnectCause;
    }
    public final android.os.Bundle getExtras() {
        synchronized (mExtrasLock) {
            return mExtras == null ? null : new android.os.Bundle(mExtras);
        }
    }
    public final int getState() {
        return mState;
    }
    public final android.telecom.StatusHints getStatusHints() {
        return mStatusHints;
    }
    public final android.telecom.Connection.VideoProvider getVideoProvider() {
        return mVideoProvider;
    }
    public final int getVideoState() {
        return mVideoState;
    }
    public void handleRttUpgradeResponse(android.telecom.Connection.RttTextStream p0) {
        throw new droiduin.NotImplemented("android.telecom.Connection#handleRttUpgradeResponse(android.telecom.Connection.RttTextStream)");
    }
    public final boolean isRingbackRequested() {
        return mRingbackRequested;
    }
    public final void notifyConferenceMergeFailed() {
        // No Telecom service to notify.
    }
    public void onAbort() {
    }
    public void onAddConferenceParticipants(java.util.List<android.net.Uri> p0) {
    }
    public void onAnswer(int p0) {
        onAnswer();
    }
    public void onAnswer() {
    }
    public void onAvailableCallEndpointsChanged(java.util.List<android.telecom.CallEndpoint> p0) {
    }
    @Deprecated public void onCallAudioStateChanged(android.telecom.CallAudioState p0) {
    }
    public void onCallEndpointChanged(android.telecom.CallEndpoint p0) {
    }
    public void onCallEvent(String p0, android.os.Bundle p1) {
    }
    public void onDeflect(android.net.Uri p0) {
    }
    public void onDisconnect() {
    }
    public void onExtrasChanged(android.os.Bundle p0) {
    }
    public void onHandoverComplete() {
    }
    public void onHold() {
    }
    public void onMuteStateChanged(boolean p0) {
    }
    public void onPlayDtmfTone(char p0) {
    }
    public void onPostDialContinue(boolean p0) {
    }
    public void onPullExternalCall() {
    }
    public void onReject() {
    }
    public void onReject(int p0) {
        onReject();
    }
    public void onReject(String p0) {
    }
    public void onSeparate() {
    }
    public void onShowIncomingCallUi() {
    }
    public void onSilence() {
    }
    public void onStartRtt(android.telecom.Connection.RttTextStream p0) {
    }
    public void onStateChanged(int p0) {
    }
    public void onStopDtmfTone() {
    }
    public void onStopRtt() {
    }
    public void onTrackedByNonUiService(boolean p0) {
    }
    public void onUnhold() {
    }
    public void onUsingAlternativeUi(boolean p0) {
    }
    public static String propertiesToString(int p0) {
        throw new droiduin.NotImplemented("android.telecom.Connection#propertiesToString(int)");
    }
    public final void putExtras(android.os.Bundle p0) {
        checkImmutable();
        if (p0 == null) {
            return;
        }
        synchronized (mExtrasLock) {
            if (mExtras == null) {
                mExtras = new android.os.Bundle();
            }
            mExtras.putAll(p0);
        }
    }
    public final void queryLocationForEmergency(long p0, String p1, java.util.concurrent.Executor p2, android.os.OutcomeReceiver<android.location.Location, android.telecom.QueryLocationException> p3) {
        throw new droiduin.NotImplemented("android.telecom.Connection#queryLocationForEmergency(long,java.lang.String,java.util.concurrent.Executor,android.os.OutcomeReceiver)");
    }
    public final void removeExtras(java.util.List<java.lang.String> p0) {
        synchronized (mExtrasLock) {
            if (mExtras != null) {
                for (String key : p0) {
                    mExtras.remove(key);
                }
            }
        }
    }
    public final void removeExtras(java.lang.String... p0) {
        removeExtras(java.util.Arrays.asList(p0));
    }
    @Deprecated public void requestBluetoothAudio(android.bluetooth.BluetoothDevice p0) {
        // No Telecom service routes audio.
    }
    public final void requestCallEndpointChange(android.telecom.CallEndpoint p0, java.util.concurrent.Executor p1, android.os.OutcomeReceiver<java.lang.Void, android.telecom.CallEndpointException> p2) {
        throw new droiduin.NotImplemented("android.telecom.Connection#requestCallEndpointChange(android.telecom.CallEndpoint,java.util.concurrent.Executor,android.os.OutcomeReceiver)");
    }
    public void sendConnectionEvent(String p0, android.os.Bundle p1) {
        // No Telecom service to receive the event.
    }
    public final void sendRemoteRttRequest() {
        throw new droiduin.NotImplemented("android.telecom.Connection#sendRemoteRttRequest()");
    }
    public final void sendRttInitiationFailure(int p0) {
        throw new droiduin.NotImplemented("android.telecom.Connection#sendRttInitiationFailure(int)");
    }
    public final void sendRttInitiationSuccess() {
        throw new droiduin.NotImplemented("android.telecom.Connection#sendRttInitiationSuccess()");
    }
    public final void sendRttSessionRemotelyTerminated() {
        throw new droiduin.NotImplemented("android.telecom.Connection#sendRttSessionRemotelyTerminated()");
    }
    public final void setActive() {
        checkImmutable();
        setRingbackRequested(false);
        setState(STATE_ACTIVE);
    }
    public final void setAddress(android.net.Uri p0, int p1) {
        checkImmutable();
        mAddress = p0;
        mAddressPresentation = p1;
    }
    public final void setAudioModeIsVoip(boolean p0) {
        checkImmutable();
        mAudioModeIsVoip = p0;
    }
    @Deprecated public final void setAudioRoute(int p0) {
        // No Telecom service routes audio.
    }
    public final void setCallerDisplayName(String p0, int p1) {
        checkImmutable();
        mCallerDisplayName = p0;
        mCallerDisplayNamePresentation = p1;
    }
    public final void setCallerNumberVerificationStatus(int p0) {
        checkImmutable();
        mCallerNumberVerificationStatus = p0;
    }
    public final void setConferenceableConnections(java.util.List<android.telecom.Connection> p0) {
        mConferenceables.clear();
        for (android.telecom.Connection c : p0) {
            if (!mConferenceables.contains(c)) {
                mConferenceables.add(c);
            }
        }
    }
    public final void setConferenceables(java.util.List<android.telecom.Conferenceable> p0) {
        mConferenceables.clear();
        for (android.telecom.Conferenceable c : p0) {
            if (!mConferenceables.contains(c)) {
                mConferenceables.add(c);
            }
        }
    }
    public final void setConnectionCapabilities(int p0) {
        checkImmutable();
        mConnectionCapabilities = p0;
    }
    public final void setConnectionProperties(int p0) {
        checkImmutable();
        mConnectionProperties = p0;
    }
    public final void setDialing() {
        checkImmutable();
        setState(STATE_DIALING);
    }
    public final void setDisconnected(android.telecom.DisconnectCause p0) {
        checkImmutable();
        mDisconnectCause = p0;
        setState(STATE_DISCONNECTED);
    }
    public final void setExtras(android.os.Bundle p0) {
        checkImmutable();
        putExtras(p0);
        if (mPreviousExtraKeys != null) {
            java.util.List<String> toRemove = new java.util.ArrayList<>();
            for (String oldKey : mPreviousExtraKeys) {
                if (p0 == null || !p0.containsKey(oldKey)) {
                    toRemove.add(oldKey);
                }
            }
            if (!toRemove.isEmpty()) {
                removeExtras(toRemove);
            }
        }
        if (mPreviousExtraKeys == null) {
            mPreviousExtraKeys = new java.util.HashSet<>();
        }
        mPreviousExtraKeys.clear();
        if (p0 != null) {
            mPreviousExtraKeys.addAll(p0.keySet());
        }
    }
    public final void setInitialized() {
        checkImmutable();
        setState(STATE_NEW);
    }
    public final void setInitializing() {
        checkImmutable();
        setState(STATE_INITIALIZING);
    }
    public final void setNextPostDialChar(char p0) {
        checkImmutable();
    }
    public final void setOnHold() {
        checkImmutable();
        setState(STATE_HOLDING);
    }
    public final void setPostDialWait(String p0) {
        checkImmutable();
    }
    public final void setPulling() {
        setState(STATE_PULLING_CALL);
    }
    public final void setRingbackRequested(boolean p0) {
        checkImmutable();
        mRingbackRequested = p0;
    }
    public final void setRinging() {
        checkImmutable();
        setState(STATE_RINGING);
    }
    public final void setStatusHints(android.telecom.StatusHints p0) {
        checkImmutable();
        mStatusHints = p0;
    }
    public final void setVideoProvider(android.telecom.Connection.VideoProvider p0) {
        checkImmutable();
        mVideoProvider = p0;
    }
    public final void setVideoState(int p0) {
        checkImmutable();
        mVideoState = p0;
    }
    public static String stateToString(int p0) {
        switch (p0) {
            case STATE_INITIALIZING: return "INITIALIZING";
            case STATE_NEW: return "NEW";
            case STATE_RINGING: return "RINGING";
            case STATE_DIALING: return "DIALING";
            case STATE_PULLING_CALL: return "PULLING_CALL";
            case STATE_ACTIVE: return "ACTIVE";
            case STATE_HOLDING: return "HOLDING";
            case STATE_DISCONNECTED: return "DISCONNECTED";
            default: return "UNKNOWN";
        }
    }
    public static final class RttModifyStatus {
        public static final int SESSION_MODIFY_REQUEST_FAIL = 2;
        public static final int SESSION_MODIFY_REQUEST_INVALID = 3;
        public static final int SESSION_MODIFY_REQUEST_REJECTED_BY_REMOTE = 5;
        public static final int SESSION_MODIFY_REQUEST_SUCCESS = 1;
        public static final int SESSION_MODIFY_REQUEST_TIMED_OUT = 4;
        RttModifyStatus() {
        }
    }
    public static final class RttTextStream {
        RttTextStream() {
        }
        public String read() throws java.io.IOException {
            throw new droiduin.NotImplemented("android.telecom.Connection.RttTextStream#read()");
        }
        public String readImmediately() throws java.io.IOException {
            throw new droiduin.NotImplemented("android.telecom.Connection.RttTextStream#readImmediately()");
        }
        public void write(String p0) throws java.io.IOException {
            throw new droiduin.NotImplemented("android.telecom.Connection.RttTextStream#write(java.lang.String)");
        }
    }
    public abstract static class VideoProvider {
        public static final int SESSION_EVENT_CAMERA_FAILURE = 5;
        public static final int SESSION_EVENT_CAMERA_PERMISSION_ERROR = 7;
        public static final int SESSION_EVENT_CAMERA_READY = 6;
        public static final int SESSION_EVENT_RX_PAUSE = 1;
        public static final int SESSION_EVENT_RX_RESUME = 2;
        public static final int SESSION_EVENT_TX_START = 3;
        public static final int SESSION_EVENT_TX_STOP = 4;
        public static final int SESSION_MODIFY_REQUEST_FAIL = 2;
        public static final int SESSION_MODIFY_REQUEST_INVALID = 3;
        public static final int SESSION_MODIFY_REQUEST_REJECTED_BY_REMOTE = 5;
        public static final int SESSION_MODIFY_REQUEST_SUCCESS = 1;
        public static final int SESSION_MODIFY_REQUEST_TIMED_OUT = 4;
        public VideoProvider() {
        }
        public void changeCameraCapabilities(android.telecom.VideoProfile.CameraCapabilities p0) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#changeCameraCapabilities(android.telecom.VideoProfile.CameraCapabilities)");
        }
        public void changePeerDimensions(int p0, int p1) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#changePeerDimensions(int,int)");
        }
        public void changeVideoQuality(int p0) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#changeVideoQuality(int)");
        }
        public void handleCallSessionEvent(int p0) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#handleCallSessionEvent(int)");
        }
        public abstract void onRequestCameraCapabilities();
        public abstract void onRequestConnectionDataUsage();
        public abstract void onSendSessionModifyRequest(android.telecom.VideoProfile p0, android.telecom.VideoProfile p1);
        public abstract void onSendSessionModifyResponse(android.telecom.VideoProfile p0);
        public abstract void onSetCamera(String p0);
        public abstract void onSetDeviceOrientation(int p0);
        public abstract void onSetDisplaySurface(android.view.Surface p0);
        public abstract void onSetPauseImage(android.net.Uri p0);
        public abstract void onSetPreviewSurface(android.view.Surface p0);
        public abstract void onSetZoom(float p0);
        public void receiveSessionModifyRequest(android.telecom.VideoProfile p0) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#receiveSessionModifyRequest(android.telecom.VideoProfile)");
        }
        public void receiveSessionModifyResponse(int p0, android.telecom.VideoProfile p1, android.telecom.VideoProfile p2) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#receiveSessionModifyResponse(int,android.telecom.VideoProfile,android.telecom.VideoProfile)");
        }
        public void setCallDataUsage(long p0) {
            throw new droiduin.NotImplemented("android.telecom.Connection.VideoProvider#setCallDataUsage(long)");
        }
    }
}
