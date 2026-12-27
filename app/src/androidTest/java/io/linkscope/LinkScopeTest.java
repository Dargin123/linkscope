package io.linkscope;

import android.app.Instrumentation;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.test.ActivityInstrumentationTestCase2;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

@SuppressWarnings("deprecation")
public final class LinkScopeTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public LinkScopeTest() {
        super(MainActivity.class);
    }

    public void testHttpsMetricsIgnoreFailedAttempts() {
        Probe.Reading partial = new Probe.Reading(1, Routes.WIFI, "Wi-Fi", false,
                true, -1, new int[]{22, -1, 41}, "DE");
        assertEquals(31, partial.ping());
        assertEquals(-1, partial.jitter());
        assertEquals(1, partial.failures());
        assertEquals("Частичная доступность", partial.status());
        assertEquals("Германия", partial.countryName());

        Probe.Reading good = new Probe.Reading(2, "vpn", "VPN", true,
                true, 20, new int[]{11, 40, 31}, "NL");
        assertEquals(31, good.ping());
        assertEquals(19, good.jitter());
        assertEquals("Интернет доступен", good.status());
    }

    public void testOfflineReadingAndProviderRegistration() {
        MainActivity activity = getActivity();
        Probe.Reading offline = Probe.check(new Routes.Route(null, "offline", "Без сети",
                false, false), () -> true);
        assertEquals("Нет подключения", offline.status());
        assertEquals(-1, offline.ping());
        assertEquals(3, offline.failures());
        ComponentName provider = new ComponentName(activity, ScopeWidget.class);
        assertTrue(AppWidgetManager.getInstance(activity).getInstalledProviders().stream()
                .anyMatch(item -> provider.equals(item.provider) && item.updatePeriodMillis == 1800000
                        && item.targetCellWidth == 2 && item.targetCellHeight == 2));
    }

    public void testRefreshControlCompletesAndUpdatesDashboard() throws Exception {
        MainActivity activity = getActivity();
        Instrumentation instrumentation = getInstrumentation();
        View root = activity.getWindow().getDecorView();
        Button refresh = null;
        for (int attempt = 0; attempt < 120 && refresh == null; attempt++) {
            instrumentation.waitForIdleSync();
            TextView found = find(root, "Обновить");
            if (found instanceof Button button && button.isEnabled()) refresh = button;
            else Thread.sleep(250);
        }
        assertNotNull(refresh);
        Button control = refresh;
        Probe.Reading previous = new Store(activity).latest();
        instrumentation.runOnMainSync(control::performClick);
        for (int attempt = 0; attempt < 120; attempt++) {
            instrumentation.waitForIdleSync();
            Probe.Reading current = new Store(activity).latest();
            if (control.isEnabled() && current != null
                    && (previous == null || current.time() != previous.time())) {
                assertNotNull(find(root, "Состояние сети"));
                assertNotNull(find(root, current.status()));
                assertNotNull(find(root, "Настройки VPN"));
                assertNotNull(find(root, "Измерить скорость"));
                return;
            }
            Thread.sleep(250);
        }
        fail("Refresh did not save and render a new reading");
    }

    private static TextView find(View view, String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return text;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }
}
