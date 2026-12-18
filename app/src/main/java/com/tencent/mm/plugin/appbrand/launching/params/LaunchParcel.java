package com.tencent.mm.plugin.appbrand.launching.params;

import android.os.Parcel;
import android.os.Parcelable;

import com.tencent.mm.plugin.appbrand.report.AppBrandStatObject;

import java.util.ArrayList;


public final class LaunchParcel implements Parcelable {
    private String userName;
    private String appId;
    private String path;
    private AppBrandStatObject statObject;

    public LaunchParcel(String userName, String appId, String path) {
        this.userName = userName;
        this.appId = appId == null ? "" : appId;
        this.path = path == null ? "" : path;
        this.statObject = new AppBrandStatObject();
    }

    private LaunchParcel(Parcel in) {
        this.userName = in.readString();
        this.appId = in.readString();
        in.readInt();
        in.readInt();
        in.readInt();
        this.path = in.readString();
        in.readString();
        in.readString();
        this.statObject = in.readParcelable(AppBrandStatObject.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readLong();
        in.readLong();
        in.readString();
        in.readPersistableBundle(LaunchParcel.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readInt();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readPersistableBundle(LaunchParcel.class.getClassLoader());
        in.readString();
        in.readInt();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readStringList(new ArrayList<String>());
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readInt();
        in.readInt();
        in.readString();
        in.readByte();
        in.readByte();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readString();
        in.readString();
        in.readString();
        in.readInt();
        in.readInt();
        in.readInt();
        in.readByte();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readString();
        in.readByte();
        in.readDouble();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readString();
        in.readString();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readByte();
        in.readString();
        in.readByte();
        in.readString();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readByte();
        in.readByte();
        in.readParcelable(LaunchParcel.class.getClassLoader());
        in.readString();
        in.readString();
        in.readLong();
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeString(userName);
        out.writeString(appId);
        out.writeInt(0);          // version
        out.writeInt(0);          // versionType: release
        out.writeInt(0);          // timestamp (int half of the legacy write)
        out.writeString(path);
        out.writeString(null);    // brand icon url
        out.writeString(null);    // brand info
        out.writeParcelable(statObject, flags);
        out.writeParcelable(null, flags); // launch referrer
        out.writeParcelable(null, flags); // optional params
        long now = System.currentTimeMillis();
        out.writeLong(now);       // launched time
        out.writeLong(now);       // start time
        out.writeString(null);    // source
        out.writePersistableBundle(null);
        out.writeParcelable(null, flags);
        out.writeParcelable(null, flags); // IpcDelegate y
        out.writeParcelable(null, flags); // IpcDelegate z
        out.writeInt(-1);         // preScene
        out.writeParcelable(null, flags); // IpcDelegate B
        out.writePersistableBundle(null);
        out.writeString(null);
        out.writeInt(0);
        out.writeParcelable(null, flags);
        out.writeParcelable(null, flags);
        out.writeParcelable(null, flags);
        out.writeStringList(new ArrayList<String>());
        out.writeParcelable(null, flags);
        out.writeInt(0);          // launch scene enum ordinal
        out.writeInt(0);          // open bundle ipc info id
        out.writeString("");      // share ticket
        out.writeByte((byte) 0);
        out.writeByte((byte) 0);
        out.writeParcelable(null, flags);
        out.writeString("");
        out.writeString("");
        out.writeString("d");     // default type enum
        out.writeInt(0);
        out.writeInt(0);
        out.writeInt(0);
        out.writeByte((byte) 0);
        out.writeParcelable(null, flags);
        out.writeString(null);
        out.writeByte((byte) 0);
        out.writeDouble(0.0);
        out.writeParcelable(null, flags);
        out.writeString(null);
        out.writeString(null);
        out.writeParcelable(null, flags);
        out.writeByte((byte) 0);
        out.writeString(null);
        out.writeByte((byte) 0);
        out.writeString("");
        out.writeParcelable(null, flags);
        out.writeByte((byte) 0);
        out.writeByte((byte) 0);
        out.writeParcelable(null, flags);
        out.writeString(null);
        out.writeString(null);
        out.writeLong(0L);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<LaunchParcel> CREATOR = new Creator<LaunchParcel>() {
        @Override
        public LaunchParcel createFromParcel(Parcel in) {
            return new LaunchParcel(in);
        }

        @Override
        public LaunchParcel[] newArray(int size) {
            return new LaunchParcel[size];
        }
    };
}
