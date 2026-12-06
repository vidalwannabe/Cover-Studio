package android.net;

import android.os.Parcel;
import java.util.Collections;
import java.util.List;

public final class TestUri extends Uri {
    private final String raw;

    public TestUri(String raw) {
        this.raw = raw;
    }

    @Override public Builder buildUpon() { return null; }
    @Override public String getAuthority() { return null; }
    @Override public String getEncodedAuthority() { return null; }
    @Override public String getEncodedFragment() { return null; }
    @Override public String getEncodedPath() { return null; }
    @Override public String getEncodedQuery() { return null; }
    @Override public String getEncodedSchemeSpecificPart() { return null; }
    @Override public String getEncodedUserInfo() { return null; }
    @Override public String getFragment() { return null; }
    @Override public String getHost() { return null; }
    @Override public String getLastPathSegment() { return null; }
    @Override public String getPath() { return null; }
    @Override public List<String> getPathSegments() { return Collections.emptyList(); }
    @Override public int getPort() { return -1; }
    @Override public String getQuery() { return null; }
    @Override public String getScheme() { return null; }
    @Override public String getSchemeSpecificPart() { return null; }
    @Override public String getUserInfo() { return null; }
    @Override public boolean isHierarchical() { return true; }
    @Override public boolean isRelative() { return false; }
    @Override public String toString() { return raw; }
    @Override public boolean equals(Object o) { return (o instanceof TestUri) && raw.equals(((TestUri) o).raw); }
    @Override public int hashCode() { return raw.hashCode(); }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel dest, int flags) { }
}
