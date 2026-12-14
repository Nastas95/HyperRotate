package com.nastas95.hyperrotate.privileged;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

public interface IHyperRotateUserService extends IInterface {
    int setGestureLineHidden(int hidden) throws RemoteException;
    String getGestureLineSetting() throws RemoteException;
    int grantCoreAccess(String packageName) throws RemoteException;
    int tryEnableHyperOsAutoStart(String packageName) throws RemoteException;
    int whitelistBatteryApp(String packageName) throws RemoteException;
    void destroy() throws RemoteException;

    abstract class Stub extends Binder implements IHyperRotateUserService {
        private static final String DESCRIPTOR =
                "com.nastas95.hyperrotate.privileged.IHyperRotateUserService";
        static final int TRANSACTION_setGestureLineHidden = 1;
        static final int TRANSACTION_getGestureLineSetting = 2;
        static final int TRANSACTION_grantCoreAccess = 3;
        static final int TRANSACTION_whitelistBatteryApp = 4;
        static final int TRANSACTION_tryEnableHyperOsAutoStart = 5;
        static final int TRANSACTION_destroy = 16777114;

        public Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        public static IHyperRotateUserService asInterface(IBinder binder) {
            if (binder == null) return null;
            IInterface local = binder.queryLocalInterface(DESCRIPTOR);
            if (local instanceof IHyperRotateUserService) {
                return (IHyperRotateUserService) local;
            }
            return new Proxy(binder);
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(DESCRIPTOR);
                return true;
            }
            switch (code) {
                case TRANSACTION_setGestureLineHidden:
                    data.enforceInterface(DESCRIPTOR);
                    int hidden = data.readInt();
                    int result = setGestureLineHidden(hidden);
                    reply.writeNoException();
                    reply.writeInt(result);
                    return true;
                case TRANSACTION_getGestureLineSetting:
                    data.enforceInterface(DESCRIPTOR);
                    String value = getGestureLineSetting();
                    reply.writeNoException();
                    reply.writeString(value);
                    return true;
                case TRANSACTION_grantCoreAccess:
                    data.enforceInterface(DESCRIPTOR);
                    int failures = grantCoreAccess(data.readString());
                    reply.writeNoException();
                    reply.writeInt(failures);
                    return true;
                case TRANSACTION_tryEnableHyperOsAutoStart:
                    data.enforceInterface(DESCRIPTOR);
                    int autoStartResult = tryEnableHyperOsAutoStart(data.readString());
                    reply.writeNoException();
                    reply.writeInt(autoStartResult);
                    return true;
                case TRANSACTION_whitelistBatteryApp:
                    data.enforceInterface(DESCRIPTOR);
                    int batteryResult = whitelistBatteryApp(data.readString());
                    reply.writeNoException();
                    reply.writeInt(batteryResult);
                    return true;
                case TRANSACTION_destroy:
                    data.enforceInterface(DESCRIPTOR);
                    destroy();
                    reply.writeNoException();
                    return true;
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }

        private static final class Proxy implements IHyperRotateUserService {
            private final IBinder remote;

            Proxy(IBinder remote) {
                this.remote = remote;
            }

            @Override
            public IBinder asBinder() {
                return remote;
            }

            @Override
            public int setGestureLineHidden(int hidden) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeInt(hidden);
                    remote.transact(TRANSACTION_setGestureLineHidden, data, reply, 0);
                    reply.readException();
                    return reply.readInt();
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }

            @Override
            public String getGestureLineSetting() throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    remote.transact(TRANSACTION_getGestureLineSetting, data, reply, 0);
                    reply.readException();
                    return reply.readString();
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }

            @Override
            public int grantCoreAccess(String packageName) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeString(packageName);
                    remote.transact(TRANSACTION_grantCoreAccess, data, reply, 0);
                    reply.readException();
                    return reply.readInt();
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }

            @Override
            public int tryEnableHyperOsAutoStart(String packageName) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeString(packageName);
                    remote.transact(TRANSACTION_tryEnableHyperOsAutoStart, data, reply, 0);
                    reply.readException();
                    return reply.readInt();
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }

            @Override
            public int whitelistBatteryApp(String packageName) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeString(packageName);
                    remote.transact(TRANSACTION_whitelistBatteryApp, data, reply, 0);
                    reply.readException();
                    return reply.readInt();
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }

            @Override
            public void destroy() throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    remote.transact(TRANSACTION_destroy, data, reply, 0);
                    reply.readException();
                } finally {
                    reply.recycle();
                    data.recycle();
                }
            }
        }
    }
}
