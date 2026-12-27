package io.linkscope;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TelephonyNetworkSpecifier;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class Routes {
    static final String DEFAULT = "default";
    static final String WIFI = "wifi";

    record Route(Network network, String key, String label, boolean vpn, boolean validated) {}
    record Sim(int id, int slot, String carrier, boolean dataSim, boolean available) {
        String title() {
            return "SIM " + (slot + 1) + (carrier.isBlank() ? "" : " · " + carrier);
        }
    }

    final ConnectivityManager manager;
    private final Context context;

    Routes(Context context) {
        this.context = context;
        manager = context.getSystemService(ConnectivityManager.class);
    }

    boolean canReadSims() {
        return context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    List<Sim> sims() {
        if (!canReadSims()) return List.of();
        SubscriptionManager subscriptions = context.getSystemService(SubscriptionManager.class);
        if (subscriptions == null) return List.of();
        try {
            List<SubscriptionInfo> active = subscriptions.getActiveSubscriptionInfoList();
            if (active == null) return List.of();
            List<Sim> result = new ArrayList<>();
            int dataId = SubscriptionManager.getActiveDataSubscriptionId();
            for (SubscriptionInfo info : active) {
                if (info.getSimSlotIndex() < 0) continue;
                int id = info.getSubscriptionId();
                CharSequence carrier = info.getCarrierName();
                result.add(new Sim(id, info.getSimSlotIndex(),
                        carrier == null ? "" : carrier.toString(), id == dataId,
                        find(simKey(id)) != null));
            }
            result.sort(Comparator.comparingInt(Sim::slot));
            return result;
        } catch (SecurityException | UnsupportedOperationException e) {
            return List.of();
        }
    }

    static String simKey(int id) {
        return "sim:" + id;
    }

    Route current() {
        Network network = manager.getActiveNetwork();
        NetworkCapabilities caps = manager.getNetworkCapabilities(network);
        if (caps == null) return new Route(null, "offline", "Без сети", false, false);
        boolean vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        boolean validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        String key = key(caps, true);
        return new Route(network, vpn ? "vpn" : key, label(caps, vpn), vpn, validated);
    }

    boolean stillCurrent(Route route) {
        Route current = current();
        return Objects.equals(route.network(), current.network())
                && route.key().equals(current.key()) && route.label().equals(current.label());
    }

    @SuppressWarnings("deprecation")
    Route find(String target) {
        if (DEFAULT.equals(target)) return current();
        Route active = current();
        if (!active.vpn() && active.network() != null && target.equals(active.key())) return active;
        Route first = null;
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            if (target.equals(key(caps, false))) {
                Route route = new Route(network, target, label(caps, false), false,
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
                if (route.validated()) return route;
                if (first == null) first = route;
            }
        }
        return first;
    }

    private String key(NetworkCapabilities caps, boolean isDefault) {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return WIFI;
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            Set<Integer> ids = caps.getSubscriptionIds();
            if (ids.size() == 1) return simKey(ids.iterator().next());
            if (caps.getNetworkSpecifier() instanceof TelephonyNetworkSpecifier specifier) {
                return simKey(specifier.getSubscriptionId());
            }
            if (isDefault && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                int id = SubscriptionManager.getActiveDataSubscriptionId();
                if (SubscriptionManager.isValidSubscriptionId(id)) return simKey(id);
            }
            return "mobile";
        }
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "ethernet" : "other";
    }

    private String label(NetworkCapabilities caps, boolean vpn) {
        boolean wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        boolean cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        String bearer;
        if (wifi && cell) bearer = "Wi‑Fi / мобильная сеть";
        else if (wifi) bearer = "Wi‑Fi";
        else if (cell) bearer = "Мобильная сеть";
        else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) bearer = "Ethernet";
        else return vpn ? "VPN" : "Другая сеть";
        return vpn ? "VPN · " + bearer : bearer;
    }

    CellularLease requestSim(String target) {
        return new CellularLease(target);
    }

    final class CellularLease implements AutoCloseable {
        private final CountDownLatch ready = new CountDownLatch(1);
        private final AtomicReference<Network> network = new AtomicReference<>();
        private ConnectivityManager.NetworkCallback registered;

        CellularLease(String target) {
            if (!target.startsWith("sim:") || !canReadSims()) return;
            int id = Integer.parseInt(target.substring(4));
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(new TelephonyNetworkSpecifier.Builder()
                            .setSubscriptionId(id).build())
                    .build();
            ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network candidate) {
                    network.set(candidate);
                    ready.countDown();
                }

                @Override public void onLost(Network candidate) {
                    network.compareAndSet(candidate, null);
                }

                @Override public void onUnavailable() {
                    ready.countDown();
                }
            };
            try {
                manager.requestNetwork(request, callback, 5000);
                registered = callback;
            } catch (SecurityException | IllegalArgumentException ignored) {
                ready.countDown();
            }
        }

        Network await() throws InterruptedException {
            if (registered == null) return null;
            ready.await(5500, TimeUnit.MILLISECONDS);
            return network.get();
        }

        @Override public void close() {
            if (registered != null) manager.unregisterNetworkCallback(registered);
        }
    }
}
