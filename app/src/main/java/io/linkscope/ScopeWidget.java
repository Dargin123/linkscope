package io.linkscope;

import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import java.text.DateFormat;
import java.util.Date;

public final class ScopeWidget extends AppWidgetProvider {
    static final String REFRESH = "io.linkscope.REFRESH_WIDGET";
    private static final int JOB = 710;

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        renderAll(context, false);
        schedule(context);
    }

    @Override public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (REFRESH.equals(intent.getAction())) schedule(context);
    }

    private static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(JOB) != null) return;
        JobInfo job = new JobInfo.Builder(JOB, new ComponentName(context, WidgetJob.class))
                .setOverrideDeadline(0).build();
        if (scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) renderAll(context, true);
    }

    static void renderAll(Context context, boolean busy) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName provider = new ComponentName(context, ScopeWidget.class);
        if (manager.getAppWidgetIds(provider).length == 0) return;
        Store store = new Store(context);
        Routes.Route active = new Routes(context).current();
        Probe.Reading latest = store.latest();
        boolean same = latest != null && latest.key().equals(active.key())
                && latest.route().equals(active.label());
        RemoteViews view = new RemoteViews(context.getPackageName(), R.layout.scope_widget);
        String vpn = active.vpn() ? "VPN вкл." : "VPN выкл.";
        String status = same ? switch (latest.status()) {
            case "Интернет доступен" -> "Связь есть";
            case "Частичная доступность" -> "Доступ частичный";
            case "Сервисы недоступны" -> "Нет ответа";
            default -> latest.status();
        } : "Ожидает проверки";
        String route = same && !latest.country().isEmpty() ? vpn + " · " + latest.country() : vpn;
        String latency = same
                ? (latest.ping() < 0 ? "— мс" : latest.ping() + " мс") + " · " + time(latest.time())
                : active.label();
        Probe.Speed speed = store.speed(active.key());
        view.setTextViewText(R.id.widget_status, busy ? "Проверяем…" : status);
        view.setTextViewText(R.id.widget_route, route);
        view.setTextViewText(R.id.widget_latency, latency);
        view.setTextViewText(R.id.widget_speed, speed == null ? "Скорость —" : speed.text());
        view.setContentDescription(R.id.widget_speed,
                speed == null ? null : speed.text() + " · " + time(speed.time()));
        view.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        view.setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(context, 0,
                new Intent(context, ScopeWidget.class).setAction(REFRESH), PendingIntent.FLAG_IMMUTABLE));
        manager.updateAppWidget(provider, view);
    }

    static String time(long millis) {
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(millis));
    }
}
