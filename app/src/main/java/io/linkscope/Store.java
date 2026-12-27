package io.linkscope;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class Store {
    private static final String HISTORY = "history";
    private static final int LIMIT = 60;
    private final SharedPreferences preferences;

    Store(Context context) {
        preferences = context.getSharedPreferences("measurements", Context.MODE_PRIVATE);
    }

    List<Probe.Reading> history() {
        List<Probe.Reading> result = new ArrayList<>();
        try {
            JSONArray entries = new JSONArray(preferences.getString(HISTORY, "[]"));
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                JSONArray encoded = entry.optJSONArray("samples");
                if (encoded == null || encoded.length() != 3) continue;
                int[] samples = {encoded.optInt(0, -1), encoded.optInt(1, -1), encoded.optInt(2, -1)};
                result.add(new Probe.Reading(entry.optLong("time"), entry.optString("key"),
                        entry.optString("route"), entry.optBoolean("vpn"), entry.optBoolean("validated"),
                        entry.optInt("google", -1), samples, entry.optString("country")));
            }
        } catch (JSONException ignored) {
            // Corrupt local history can be replaced by the next measurement.
        }
        return result;
    }

    Probe.Reading latest() {
        List<Probe.Reading> entries = history();
        return entries.isEmpty() ? null : entries.get(entries.size() - 1);
    }

    void save(Probe.Reading reading) {
        synchronized (Store.class) {
            List<Probe.Reading> entries = history();
            if (!entries.isEmpty() && entries.get(entries.size() - 1).time() >= reading.time()) return;
            entries.add(reading);
            JSONArray result = new JSONArray();
            for (int start = Math.max(0, entries.size() - LIMIT); start < entries.size(); start++) {
                Probe.Reading entry = entries.get(start);
                try {
                    JSONArray samples = new JSONArray();
                    for (int sample : entry.samples()) samples.put(sample);
                    result.put(new JSONObject().put("time", entry.time()).put("key", entry.key())
                            .put("route", entry.route()).put("vpn", entry.vpn())
                            .put("validated", entry.validated()).put("google", entry.googleMs())
                            .put("samples", samples).put("country", entry.country()));
                } catch (JSONException e) {
                    throw new IllegalStateException(e);
                }
            }
            preferences.edit().putString(HISTORY, result.toString()).apply();
        }
    }

    Probe.Speed speed(String key) {
        try {
            JSONObject entry = new JSONObject(preferences.getString("speed_" + key, "{}"));
            if (!entry.has("time")) return null;
            return new Probe.Speed(entry.getLong("time"), entry.getDouble("down"),
                    entry.getDouble("up"), entry.optString("error"));
        } catch (JSONException e) {
            return null;
        }
    }

    void saveSpeed(String key, Probe.Speed speed) {
        try {
            String value = new JSONObject().put("time", speed.time()).put("down", speed.down())
                    .put("up", speed.up()).put("error", speed.error()).toString();
            preferences.edit().putString("speed_" + key, value).apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
