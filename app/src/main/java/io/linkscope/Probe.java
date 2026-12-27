package io.linkscope;

import android.net.Network;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Probe {
    private static final String TRACE = "https://www.cloudflare.com/cdn-cgi/trace";
    private static final String GOOGLE = "https://www.gstatic.com/generate_204";
    private static final String SPEED = "https://fra.speedtest.clouvider.net/backend/";
    private static final int DOWNLOAD_MIB = 4;
    private static final int DOWNLOAD_BYTES = DOWNLOAD_MIB * 1024 * 1024;
    private static final int UPLOAD_BYTES = 1024 * 1024;
    private static final Pattern LOCATION = Pattern.compile("(?m)^loc=([A-Z]{2})\\r?$");

    interface Guard { boolean allowed(); }

    record Reading(long time, String key, String route, boolean vpn, boolean validated,
                   int googleMs, int[] samples, String country) {
        int ping() {
            List<Integer> values = new ArrayList<>();
            for (int sample : samples) if (sample >= 0) values.add(sample);
            Collections.sort(values);
            int count = values.size();
            if (count == 0) return -1;
            return (values.get(count / 2) + values.get((count - 1) / 2)) / 2;
        }

        int jitter() {
            int total = 0;
            int pairs = 0;
            for (int i = 1; i < samples.length; i++) {
                if (samples[i] < 0 || samples[i - 1] < 0) continue;
                total += Math.abs(samples[i] - samples[i - 1]);
                pairs++;
            }
            return pairs == 0 ? -1 : total / pairs;
        }

        int failures() {
            int count = 0;
            for (int value : samples) if (value < 0) count++;
            return count;
        }

        String status() {
            if ("offline".equals(key)) return "Нет подключения";
            if (googleMs >= 0 && ping() >= 0) return "Интернет доступен";
            if (googleMs >= 0 || ping() >= 0 || validated) return "Частичная доступность";
            return "Сервисы недоступны";
        }

        String countryName() {
            return country.isEmpty() ? "—"
                    : new Locale.Builder().setRegion(country).build().getDisplayCountry(new Locale("ru"));
        }
    }

    record Speed(long time, double down, double up, String error) {
        String text() {
            return "↓ " + rate(down) + "   ↑ " + rate(up) + " Мбит/с";
        }

        private static String rate(double value) {
            return value < 0 ? "—" : String.format(new Locale("ru"), "%.1f", value);
        }
    }

    static Reading check(Routes.Route route, Guard guard) {
        int[] samples = {-1, -1, -1};
        String region = "";
        int google = -1;
        if (route.network() != null) {
            for (int i = 0; i < samples.length && guard.allowed(); i++) {
                HttpURLConnection connection = null;
                long start = SystemClock.elapsedRealtime();
                try {
                    connection = open(route.network(), TRACE + "?t=" + start, 2200);
                    if (connection.getResponseCode() != 200) continue;
                    String body;
                    try (InputStream input = connection.getInputStream()) {
                        body = new String(readSmall(input, start + 3000), StandardCharsets.UTF_8);
                    }
                    Matcher match = LOCATION.matcher(body);
                    if (body.startsWith("fl=") && match.find()) {
                        samples[i] = elapsed(start);
                        region = match.group(1);
                        if ("XX".equals(region)) region = "";
                    }
                } catch (IOException ignored) {
                    // This attempt counts as failed.
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
            if (guard.allowed()) google = checkGoogle(route.network());
        }
        return new Reading(System.currentTimeMillis(), route.key(), route.label(), route.vpn(),
                route.validated(), google, samples, region);
    }

    private static int checkGoogle(Network network) {
        HttpURLConnection connection = null;
        long start = SystemClock.elapsedRealtime();
        try {
            connection = open(network, GOOGLE, 2200);
            return connection.getResponseCode() == 204 ? elapsed(start) : -1;
        } catch (IOException e) {
            return -1;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static Speed speed(Network network, Guard guard) {
        double down = guard.allowed() ? transfer(network, false, guard) : -1;
        double up = guard.allowed() ? transfer(network, true, guard) : -1;
        String error = down < 0 && up < 0 ? "Тестовый сервер недоступен"
                : down < 0 || up < 0 ? "Один из замеров не завершился" : "";
        return new Speed(System.currentTimeMillis(), down, up, error);
    }

    private static double transfer(Network network, boolean upload, Guard guard) {
        long start = SystemClock.elapsedRealtime();
        int expected = upload ? UPLOAD_BYTES : DOWNLOAD_BYTES;
        HttpURLConnection connection = null;
        try {
            String endpoint = upload ? "empty.php?r=" : "garbage.php?ckSize=" + DOWNLOAD_MIB + "&r=";
            connection = open(network, SPEED + endpoint + start, 12000);
            byte[] buffer = new byte[32 * 1024];
            if (upload) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/octet-stream");
                connection.setFixedLengthStreamingMode(expected);
                try (OutputStream output = connection.getOutputStream()) {
                    for (int written = 0; written < expected; ) {
                        verifyTransfer(guard, start);
                        int size = Math.min(buffer.length, expected - written);
                        output.write(buffer, 0, size);
                        written += size;
                    }
                }
                int status = connection.getResponseCode();
                if (status < 200 || status >= 300) return -1;
            } else {
                if (connection.getResponseCode() != 200) return -1;
                int received = 0;
                try (InputStream input = connection.getInputStream()) {
                    while (received < expected) {
                        verifyTransfer(guard, start);
                        int size = input.read(buffer, 0, Math.min(buffer.length, expected - received));
                        if (size < 0) break;
                        received += size;
                    }
                }
                if (received != expected) return -1;
            }
            verifyTransfer(guard, start);
            return expected * 8.0 / (1000.0 * elapsed(start));
        } catch (IOException e) {
            return -1;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static void verifyTransfer(Guard guard, long start) throws IOException {
        if (elapsed(start) > 25000 || !guard.allowed()) throw new IOException("Transfer interrupted");
    }

    private static HttpURLConnection open(Network network, String path, int timeout) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) network.openConnection(new URL(path));
        connection.setConnectTimeout(timeout);
        connection.setReadTimeout(timeout);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept-Encoding", "identity");
        return connection;
    }

    private static byte[] readSmall(InputStream input, long deadline) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        while (output.size() < 4096 && SystemClock.elapsedRealtime() <= deadline) {
            int size = input.read(buffer, 0, Math.min(buffer.length, 4096 - output.size()));
            if (size < 0) return output.toByteArray();
            output.write(buffer, 0, size);
        }
        throw new IOException("Trace response exceeded limits");
    }

    private static int elapsed(long start) {
        return (int) Math.max(1, SystemClock.elapsedRealtime() - start);
    }
}
