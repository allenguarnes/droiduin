/*
 * Copyright 2007, The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/os/IMessenger.aidl @ android-15.0.0_r36

package android.os;

/**
 * The binder interface behind a {@link Messenger}: {@code oneway interface IMessenger { void
 * send(in Message msg); }}, written out as the aidl tool would. The descriptor and the
 * transaction code are AOSP's, so a Messenger crosses processes like Android's: a peer that
 * checks {@code getInterfaceDescriptor()} (GMS's MessengerIpcClient) sees
 * {@code android.os.IMessenger}.
 */
interface IMessenger extends IInterface {
    String DESCRIPTOR = "android.os.IMessenger";

    void send(Message msg) throws RemoteException;

    abstract class Stub extends Binder implements IMessenger {
        static final int TRANSACTION_send = IBinder.FIRST_CALL_TRANSACTION;

        Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        /** The binder as an IMessenger: the local stub, or a proxy for another process's. */
        static IMessenger asInterface(IBinder obj) {
            if (obj == null) {
                return null;
            }
            IInterface local = obj.queryLocalInterface(DESCRIPTOR);
            if (local instanceof IMessenger messenger) {
                return messenger;
            }
            return new Proxy(obj);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == TRANSACTION_send) {
                data.enforceInterface(DESCRIPTOR);
                Message msg = data.readInt() != 0 ? Message.CREATOR.createFromParcel(data) : null;
                send(msg);
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }

        private static final class Proxy implements IMessenger {
            private final IBinder mRemote;

            Proxy(IBinder remote) {
                mRemote = remote;
            }

            @Override
            public IBinder asBinder() {
                return mRemote;
            }

            @Override
            public void send(Message msg) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (msg != null) {
                        data.writeInt(1);
                        msg.writeToParcel(data, 0);
                    } else {
                        data.writeInt(0);
                    }
                    mRemote.transact(TRANSACTION_send, data, null, IBinder.FLAG_ONEWAY);
                } finally {
                    data.recycle();
                }
            }
        }
    }
}
