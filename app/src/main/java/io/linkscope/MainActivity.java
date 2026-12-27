package io.linkscope;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int BG = 0xff10141a;
    private static final int PANEL = 0xff171d25;
    private static final int LINE = 0xff344251;
    private static final int BORDER = 0xff6d7b8c;
    private static final int TEXT = 0xfff1f4f7;
    private static final int MUTED = 0xffaab5c4;
    private static final int BLUE = 0xffa9cbff;
    private static final int GREEN = 0xffa1ddc2;
    private static final int AMBER = 0xffffce9c;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Button> actions = new ArrayList<>();
    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            if (!busy) refresh();
            handler.postDelayed(this, 45000);
        }
    };

    private Routes routes;
    private Store store;
    private LinearLayout root;
    private LinearLayout simGroup;
    private TextView status;
    private TextView routeLabel;
    private TextView ping;
    private TextView country;
    private TextView freshness;
    private TextView detail;
    private TextView comparisons;
    private TextView speedLabel;
    private TextView wifiLabel;
    private TextView notice;
    private PulseGraph graph;
    private Button wifiTest;
    private Button currentTest;
    private Button refreshButton;
    private boolean busy;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        routes = new Routes(this);
        store = new Store(this);
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(window);
        build();
        render();
    }

    @Override public void onResume() {
        super.onResume();
        render();
        handler.post(periodic);
    }

    @Override public void onPause() {
        handler.removeCallbacks(periodic);
        super.onPause();
    }

    private void build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(false);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            int width = view.getWidth() > 0 ? view.getWidth() : getResources().getDisplayMetrics().widthPixels;
            int available = Math.min(dp(650), width - bars.left - bars.right);
            if (root != null && available > 0 && root.getLayoutParams().width != available) {
                android.view.ViewGroup.LayoutParams params = root.getLayoutParams();
                params.width = available;
                root.setLayoutParams(params);
            }
            return WindowInsets.CONSUMED;
        });
        FrameLayout center = new FrameLayout(this);
        scroll.addView(center);
        root = column();
        root.setPadding(dp(20), dp(12), dp(20), dp(32));
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(650));
        center.addView(root, new FrameLayout.LayoutParams(width, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setContentView(scroll);

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_pulse);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView name = text("LinkScope", 19, TEXT, true);
        LinearLayout.LayoutParams growing = new LinearLayout.LayoutParams(0, -2, 1);
        growing.leftMargin = dp(10);
        header.addView(name, growing);
        refreshButton = button("Обновить", false, v -> refresh());
        header.addView(refreshButton);
        actions.add(refreshButton);

        heading(root, "Состояние сети", 28, 16);
        LinearLayout hero = panel(root, 12);
        routeLabel = text("", 14, BLUE, true);
        hero.addView(routeLabel);
        status = text("", 26, TEXT, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(hero, status, 5);
        freshness = text("", 13, MUTED, false);
        add(hero, freshness, 4);
        LinearLayout values = row();
        add(hero, values, 14);
        ping = metric(values, "Задержка HTTPS");
        country = metric(values, "Страна выхода");
        graph = new PulseGraph();
        LinearLayout.LayoutParams graphSize = new LinearLayout.LayoutParams(-1, dp(58));
        graphSize.topMargin = dp(12);
        hero.addView(graph, graphSize);
        detail = text("", 13, MUTED, false);
        add(hero, detail, 7);
        Button vpnSettings = button("Настройки VPN", false, v -> vpnSettings());
        add(hero, vpnSettings, 12);

        LinearLayout speedCard = panel(root, 12);
        heading(speedCard, "Скорость текущего маршрута", 18, 0);
        speedLabel = text("", 16, TEXT, false);
        add(speedCard, speedLabel, 6);
        currentTest = button("Измерить скорость", true, v -> test(Routes.DEFAULT));
        add(speedCard, currentTest, 10);
        actions.add(currentTest);
        notice = text("", 14, AMBER, false);
        notice.setVisibility(View.GONE);
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(root, notice, 10);

        heading(root, "Wi‑Fi и SIM", 22, 24);
        LinearLayout wifi = panel(root, 10);
        heading(wifi, "Wi‑Fi", 18, 0);
        wifiLabel = text("", 14, MUTED, false);
        add(wifi, wifiLabel, 5);
        wifiTest = button("Тест Wi‑Fi", false, v -> test(Routes.WIFI));
        add(wifi, wifiTest, 8);
        actions.add(wifiTest);
        simGroup = column();
        root.addView(simGroup);

        heading(root, "Доступность сервисов", 22, 24);
        LinearLayout availability = panel(root, 10);
        comparisons = text("", 15, TEXT, false);
        comparisons.setLineSpacing(dp(4), 1f);
        availability.addView(comparisons);
        add(availability, text("Отдельные проверки Cloudflare и Google помогают заметить частичную доступность. Причину сбоя по ним определить нельзя.", 14, MUTED, false), 8);

        heading(root, "Виджет", 22, 24);
        LinearLayout widget = panel(root, 10);
        widget.addView(text("Показывает VPN, задержку, страну и последний замер скорости. Обновляется по кнопке и примерно каждые 30 минут по расписанию Android.", 14, MUTED, false));
        add(widget, button("Добавить на главный экран", false, v -> pinWidget()), 10);
    }

    private void render() {
        if (root == null) return;
        Routes.Route active = routes.current();
        Probe.Reading last = store.latest();
        boolean matches = last != null && last.key().equals(active.key())
                && last.route().equals(active.label());
        boolean measuring = busy && refreshButton.getText().equals("Проверяем…");
        routeLabel.setText(active.vpn() ? active.label() + " · включён"
                : active.label() + " · VPN выключен");
        status.setText(measuring ? "Проверяем связь…" : matches ? last.status() : "Ожидает проверки");
        status.setTextColor(measuring || !matches ? TEXT : last.googleMs() >= 0 && last.ping() >= 0
                ? GREEN : AMBER);
        freshness.setText(matches ? "Проверено " + when(last.time()) : "Текущий маршрут");
        ping.setText(matches ? ms(last.ping()) : "—");
        country.setText(matches ? last.countryName() : "—");
        detail.setText(matches && active.network() != null
                ? "Джиттер " + ms(last.jitter()) + "  ·  Сбоев HTTPS " + last.failures() + "/3"
                : "История задержки текущего маршрута");
        graph.setHistory(store.history(), active.key());
        comparisons.setText("Cloudflare    " + checkText(matches ? last.ping() : -1, matches)
                + "\nGoogle    " + checkText(matches ? last.googleMs() : -1, matches)
                + "\nПроверка Android    " + (active.validated() ? "подтверждена" : "не подтверждена"));
        speedLabel.setText(speedSummary(active.key()));
        boolean hasWifi = routes.find(Routes.WIFI) != null;
        String wifiState = hasWifi ? "Доступен" : "Интернет по Wi‑Fi сейчас недоступен";
        wifiLabel.setText(wifiState + "\n" + speedSummary(Routes.WIFI));
        actions.removeIf(button -> isInSimGroup(button));
        simGroup.removeAllViews();
        if (!routes.canReadSims()) {
            LinearLayout panel = panel(simGroup, 10);
            panel.addView(text("Разрешите доступ к состоянию телефона, чтобы увидеть SIM и их замеры.", 14, MUTED, false));
            Button permission = button("Показать SIM", false, v -> requestPermissions(
                    new String[]{Manifest.permission.READ_PHONE_STATE}, 20));
            add(panel, permission, 8);
            actions.add(permission);
        } else {
            List<Routes.Sim> sims = routes.sims();
            if (sims.isEmpty()) {
                LinearLayout panel = panel(simGroup, 10);
                panel.addView(text("Активных SIM нет", 15, MUTED, false));
            }
            for (Routes.Sim sim : sims) {
                String key = Routes.simKey(sim.id());
                LinearLayout panel = panel(simGroup, 10);
                heading(panel, sim.title(), 18, 0);
                String label = sim.dataSim() ? "SIM для мобильных данных" : "Дополнительная SIM";
                if (!sim.available()) label += " · канал по запросу";
                add(panel, text(label + "\n" + speedSummary(key), 14, MUTED, false), 5);
                Button test = button("Тест SIM " + (sim.slot() + 1), false, v -> test(key));
                add(panel, test, 8);
                actions.add(test);
            }
        }
        for (Button button : actions) button.setEnabled(!busy);
        wifiTest.setEnabled(!busy && hasWifi);
        currentTest.setEnabled(!busy && active.network() != null);
    }

    private boolean isInSimGroup(Button button) {
        return button.getParent() instanceof LinearLayout parent && parent.getParent() == simGroup;
    }

    private void refresh() {
        if (busy) return;
        busy = true;
        refreshButton.setText("Проверяем…");
        setNotice("");
        render();
        Checks.POOL.execute(() -> {
            try {
                complete(Checks.diagnose(getApplicationContext()) ? "" : "Маршрут изменился. Обновите проверку.");
            } catch (RuntimeException e) {
                complete("Проверку прервала система");
            }
        });
    }

    private void test(String target) {
        if (busy) return;
        if (!Routes.DEFAULT.equals(target) && routes.current().vpn()) {
            new AlertDialog.Builder(this).setTitle("Активен VPN")
                    .setMessage("Сейчас можно измерить скорость текущего маршрута через VPN. Для отдельного теста Wi‑Fi или SIM сначала отключите VPN в настройках.")
                    .setPositiveButton("Настройки VPN", (dialog, which) -> vpnSettings())
                    .setNegativeButton("Закрыть", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Замер скорости")
                .setMessage("Тест Cloudflare передаст до 6 МБ. На мобильной сети этот объём расходуется из вашего тарифа.")
                .setPositiveButton("Запустить", (dialog, which) -> runSpeed(target))
                .setNegativeButton("Отмена", null).show();
    }

    private void runSpeed(String target) {
        if (busy) return;
        busy = true;
        currentTest.setText("Измеряем…");
        setNotice("Измеряем скорость. Это может занять несколько секунд.");
        render();
        Checks.POOL.execute(() -> {
            try {
                complete(Checks.speed(getApplicationContext(), target));
            } catch (RuntimeException e) {
                complete("Система прервала замер скорости");
            }
        });
    }

    private void complete(String message) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            busy = false;
            refreshButton.setText("Обновить");
            currentTest.setText("Измерить скорость");
            setNotice(message);
            render();
        });
    }

    private void setNotice(String message) {
        notice.setText(message);
        notice.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void vpnSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_VPN_SETTINGS));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void pinWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        if (!manager.isRequestPinAppWidgetSupported() ||
                !manager.requestPinAppWidget(new ComponentName(this, ScopeWidget.class), null, null)) {
            new AlertDialog.Builder(this).setTitle("Добавление виджета")
                    .setMessage("Удерживайте свободное место на главном экране, затем выберите «Виджеты» → LinkScope.")
                    .setPositiveButton("Понятно", null).show();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] result) {
        super.onRequestPermissionsResult(code, permissions, result);
        render();
    }

    private String speedSummary(String key) {
        Probe.Speed speed = store.speed(key);
        if (speed == null) return "Замеров пока нет";
        return speed.text() + "\n" + when(speed.time())
                + (speed.error().isEmpty() ? "" : " · " + speed.error());
    }

    private static String checkText(int millis, boolean measured) {
        return millis >= 0 ? ms(millis) : measured ? "нет ответа" : "ожидает замера";
    }

    private static String ms(int millis) { return millis < 0 ? "—" : millis + " мс"; }

    private static String when(long time) {
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(time));
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setBaselineAligned(false);
        return layout;
    }

    private LinearLayout panel(LinearLayout parent, int gap) {
        LinearLayout layout = column();
        layout.setBackground(shape(PANEL, LINE, 20));
        layout.setPadding(dp(16), dp(14), dp(16), dp(14));
        add(parent, layout, gap);
        return layout;
    }

    private void add(LinearLayout parent, View view, int gap) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(gap);
        parent.addView(view, layout);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setFontFeatureSettings("tnum");
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private void heading(LinearLayout parent, String value, int size, int gap) {
        TextView heading = text(value, size, TEXT, true);
        heading.setAccessibilityHeading(true);
        add(parent, heading, gap);
    }

    private TextView metric(LinearLayout parent, String label) {
        LinearLayout part = column();
        part.setPadding(0, 0, dp(6), 0);
        parent.addView(part, new LinearLayout.LayoutParams(0, -2, 1));
        part.addView(text(label, 13, MUTED, false));
        TextView value = text("", 22, TEXT, true);
        add(part, value, 2);
        return value;
    }

    private Button button(String label, boolean primary, View.OnClickListener click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(14);
        button.setMinimumHeight(dp(48));
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{MUTED, primary ? BG : BLUE}));
        int active = primary ? BLUE : PANEL;
        GradientDrawable base = shape(active, primary ? active : BORDER, 12);
        GradientDrawable disabled = shape(PANEL, LINE, 12);
        android.graphics.drawable.StateListDrawable background =
                new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        background.addState(new int[]{android.R.attr.state_focused}, shape(active, TEXT, 12));
        background.addState(new int[]{}, base);
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x30000000 : 0x35a9cbff),
                background, null));
        button.setOnClickListener(click);
        return button;
    }

    private GradientDrawable shape(int color, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private final class PulseGraph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private List<Probe.Reading> history = List.of();
        private String route = "";

        PulseGraph() { super(MainActivity.this); }

        void setHistory(List<Probe.Reading> entries, String key) {
            history = entries.subList(Math.max(0, entries.size() - 24), entries.size());
            route = key;
            long points = history.stream().filter(entry -> entry.key().equals(route) && entry.ping() >= 0).count();
            setContentDescription(points == 0 ? "График задержки пока пустой"
                    : "График задержки HTTPS, успешных замеров: " + points);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float left = dp(3);
            float right = getWidth() - left;
            float top = dp(5);
            float bottom = getHeight() - top;
            paint.setStrokeWidth(dp(1));
            paint.setColor(LINE);
            for (int line = 0; line <= 2; line++) {
                float y = top + (bottom - top) * line / 2f;
                canvas.drawLine(left, y, right, y, paint);
            }
            int max = 100;
            for (Probe.Reading entry : history) if (entry.key().equals(route)) max = Math.max(max, entry.ping());
            float previousX = 0;
            float previousY = 0;
            boolean previous = false;
            paint.setColor(BLUE);
            paint.setStrokeWidth(dp(2));
            for (int i = 0; i < history.size(); i++) {
                Probe.Reading entry = history.get(i);
                int value = entry.ping();
                if (!entry.key().equals(route) || value < 0) {
                    previous = false;
                    continue;
                }
                float x = history.size() < 2 ? (left + right) / 2f
                        : left + (right - left) * i / (history.size() - 1);
                float y = bottom - (bottom - top) * value / max;
                if (previous) canvas.drawLine(previousX, previousY, x, y, paint);
                canvas.drawCircle(x, y, dp(2.5f), paint);
                previous = true;
                previousX = x;
                previousY = y;
            }
        }
    }
}
