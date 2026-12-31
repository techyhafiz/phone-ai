package hafiz.secretary.phone;

import android.app.Application;
import androidx.work.Configuration;

/** Let WorkManager initialize on demand without replacing the periodic update job. */
public final class PhoneApplication extends Application implements Configuration.Provider {
    @Override public Configuration getWorkManagerConfiguration() {
        return new Configuration.Builder().setJobSchedulerJobIdRange(10000,19999).build();
    }
}
