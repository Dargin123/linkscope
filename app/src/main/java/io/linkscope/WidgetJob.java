package io.linkscope;

import android.app.job.JobParameters;
import android.app.job.JobService;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WidgetJob extends JobService {
    private AtomicBoolean active;

    @Override public boolean onStartJob(JobParameters params) {
        AtomicBoolean token = new AtomicBoolean(true);
        active = token;
        Checks.POOL.execute(() -> {
            if (!token.get()) return;
            try {
                Checks.diagnose(getApplicationContext());
            } finally {
                new android.os.Handler(getMainLooper()).post(() -> {
                    if (token.getAndSet(false)) {
                        ScopeWidget.renderAll(this, false);
                        jobFinished(params, false);
                    }
                });
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (active != null) active.set(false);
        ScopeWidget.renderAll(this, false);
        return false;
    }
}
