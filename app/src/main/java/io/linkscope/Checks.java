package io.linkscope;

import android.content.Context;
import android.net.Network;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Checks {
    static final ExecutorService POOL = Executors.newSingleThreadExecutor();

    static boolean diagnose(Context context) {
        Routes routes = new Routes(context);
        Routes.Route route = routes.current();
        Probe.Reading reading = Probe.check(route, () -> routes.stillCurrent(route));
        if (!routes.stillCurrent(route)) return false;
        new Store(context).save(reading);
        ScopeWidget.renderAll(context, false);
        return true;
    }

    static String speed(Context context, String target) {
        Routes routes = new Routes(context);
        boolean defaults = Routes.DEFAULT.equals(target);
        Routes.Route current = routes.current();
        if (!defaults && current.vpn()) return "Для отдельной проверки отключите VPN";
        Routes.Route selected = routes.find(target);
        if (selected != null && selected.network() != null) {
            return runSpeed(context, routes, selected.network(), selected.key(), () -> defaults
                    ? routes.stillCurrent(selected)
                    : !routes.current().vpn()
                        && selected.network().equals(networkOf(routes.find(target))));
        }
        if (!target.startsWith("sim:")) return "Сеть для замера недоступна";
        try (Routes.CellularLease lease = routes.requestSim(target)) {
            Network network = lease.await();
            if (network == null) return "Android не предоставил интернет для этой SIM";
            return runSpeed(context, routes, network, target, () -> !routes.current().vpn()
                    && routes.manager.getNetworkCapabilities(network) != null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Замер прерван";
        }
    }

    private static Network networkOf(Routes.Route route) {
        return route == null ? null : route.network();
    }

    private static String runSpeed(Context context, Routes routes, Network network, String key,
                                   Probe.Guard guard) {
        Probe.Speed speed = Probe.speed(network, guard);
        if (!guard.allowed() || routes.manager.getNetworkCapabilities(network) == null) {
            return "Маршрут изменился. Повторите замер";
        }
        new Store(context).saveSpeed(key, speed);
        ScopeWidget.renderAll(context, false);
        return speed.error();
    }
}
