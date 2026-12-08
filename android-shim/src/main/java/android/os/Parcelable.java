package android.os;

/** Type only: ExoPlayer's Format implements it; nothing is parceled on Windows. */
public interface Parcelable {
    int describeContents();
    void writeToParcel(Parcel dest, int flags);

    interface Creator<T> {
        T createFromParcel(Parcel source);
        T[] newArray(int size);
    }
}
