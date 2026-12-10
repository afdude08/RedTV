package com.liskovsoft.youtubeapi.search;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;
import com.liskovsoft.sharedutils.helpers.Helpers;

import java.io.ByteArrayOutputStream;
import java.util.Base64;

/**
 * Replaces the engine's own SearchFilterHelper (left out of the build, see engine/build.gradle.kts): that one has a
 * table of ready-made filter codes for some combinations only, and any other combination (e.g. "this year" + "over
 * 20 minutes", or a length with a sort order) searched with no filter at all. This one writes the code for any
 * combination: YouTube's search "params" are a small protobuf, base64:
 *
 *   1: sort (0 relevance, 1 rating, 2 upload date, 3 view count)
 *   2: filters { 1: upload date (1 hour .. 5 year), 2: type (1 video, 2 channel, 3 playlist, 4 movie),
 *                3: duration (1 under 4 min, 2 over 20 min, 3 4-20 min), 8: live, 14: 4K, 25: HDR }
 */
final class SearchFilterHelper {
    private SearchFilterHelper() {
    }

    public static String toParams(int options) {
        if (options == -1 || options == 0) {
            return null;
        }

        ByteArrayOutputStream filters = new ByteArrayOutputStream();
        int uploadDate = uploadDate(options);
        int type = type(options);
        int duration = duration(options);
        // A length or a date limits the results to videos (as YouTube's own filters do)
        if (type == 0 && (uploadDate != 0 || duration != 0)) {
            type = 1;
        }
        field(filters, 1, uploadDate);
        field(filters, 2, type);
        field(filters, 3, duration);
        field(filters, 8, Helpers.check(options, SearchOptions.FEATURE_LIVE) ? 1 : 0);
        field(filters, 14, Helpers.check(options, SearchOptions.FEATURE_4K) ? 1 : 0);
        field(filters, 25, Helpers.check(options, SearchOptions.FEATURE_HDR) ? 1 : 0);

        ByteArrayOutputStream params = new ByteArrayOutputStream();
        field(params, 1, sort(options));
        byte[] f = filters.toByteArray();
        if (f.length > 0) {
            varint(params, (2 << 3) | 2); // field 2, a message
            varint(params, f.length);
            params.write(f, 0, f.length);
        }

        byte[] bytes = params.toByteArray();
        if (bytes.length == 0) {
            return null;
        }
        // Goes into the request's JSON as it would into a URL
        return Base64.getEncoder().encodeToString(bytes).replace("+", "%2B").replace("/", "%2F").replace("=", "%3D");
    }

    /** A number field, left out when 0 (the default). */
    private static void field(ByteArrayOutputStream out, int number, int value) {
        if (value == 0) {
            return;
        }
        varint(out, number << 3);
        varint(out, value);
    }

    private static void varint(ByteArrayOutputStream out, int value) {
        while ((value & ~0x7F) != 0) {
            out.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.write(value);
    }

    private static int uploadDate(int o) {
        if (Helpers.check(o, SearchOptions.UPLOAD_DATE_LAST_HOUR)) return 1;
        if (Helpers.check(o, SearchOptions.UPLOAD_DATE_TODAY)) return 2;
        if (Helpers.check(o, SearchOptions.UPLOAD_DATE_THIS_WEEK)) return 3;
        if (Helpers.check(o, SearchOptions.UPLOAD_DATE_THIS_MONTH)) return 4;
        if (Helpers.check(o, SearchOptions.UPLOAD_DATE_THIS_YEAR)) return 5;
        return 0;
    }

    private static int type(int o) {
        if (Helpers.check(o, SearchOptions.TYPE_VIDEO)) return 1;
        if (Helpers.check(o, SearchOptions.TYPE_CHANNEL)) return 2;
        if (Helpers.check(o, SearchOptions.TYPE_PLAYLIST)) return 3;
        if (Helpers.check(o, SearchOptions.TYPE_MOVIE)) return 4;
        return 0;
    }

    private static int duration(int o) {
        if (Helpers.check(o, SearchOptions.DURATION_UNDER_4)) return 1;
        if (Helpers.check(o, SearchOptions.DURATION_OVER_20)) return 2;
        if (Helpers.check(o, SearchOptions.DURATION_BETWEEN_4_20)) return 3;
        return 0;
    }

    private static int sort(int o) {
        if (Helpers.check(o, SearchOptions.SORT_BY_RATING)) return 1;
        if (Helpers.check(o, SearchOptions.SORT_BY_UPLOAD_DATE)) return 2;
        if (Helpers.check(o, SearchOptions.SORT_BY_VIEW_COUNT)) return 3;
        return 0;
    }
}
