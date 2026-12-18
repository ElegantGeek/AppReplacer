package com.tencent.mm.plugin.appbrand.report;

import android.os.Parcel;
import android.os.Parcelable;

public final class AppBrandStatObject implements Parcelable {
    public AppBrandStatObject() {
    }

    private AppBrandStatObject(Parcel in) {
        in.readInt();
        in.readString();
        in.readInt();
        in.readString();
        in.readInt();
        in.readInt();
        in.readInt();
        in.readString();
        in.readParcelable(AppBrandStatObject.class.getClassLoader());
        in.readString();
        in.readBundle(AppBrandStatObject.class.getClassLoader());
        in.readInt();
        in.readInt();
        in.readString();
        in.readString();
        in.readString();
        in.readInt();
        in.readByte();
        in.readByte();
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(1001); // scene
        out.writeString("");
        out.writeInt(1001); // scene again
        out.writeString("");
        out.writeInt(0);    // boolean
        out.writeInt(0);
        out.writeInt(0);
        out.writeString("");
        out.writeParcelable(null, flags);
        out.writeString("");
        out.writeBundle(null);
        out.writeInt(-1);
        out.writeInt(0);
        out.writeString("");
        out.writeString("");
        out.writeString("");
        out.writeInt(0);
        out.writeByte((byte) 0);
        out.writeByte((byte) 0);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<AppBrandStatObject> CREATOR = new Creator<AppBrandStatObject>() {
        @Override
        public AppBrandStatObject createFromParcel(Parcel in) {
            return new AppBrandStatObject(in);
        }

        @Override
        public AppBrandStatObject[] newArray(int size) {
            return new AppBrandStatObject[size];
        }
    };
}
