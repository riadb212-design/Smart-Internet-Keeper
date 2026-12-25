package com.smart.internetkeeper;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

public class InternetMonitorWorker extends Worker {

    public InternetMonitorWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {

        ConnectivityManager manager =
                (ConnectivityManager) getApplicationContext()
                        .getSystemService(Context.CONNECTIVITY_SERVICE);

        if (manager == null) {
            return Result.retry();
        }

        Network network = manager.getActiveNetwork();

        if (network == null) {
            return Result.success();
        }

        NetworkCapabilities capabilities =
                manager.getNetworkCapabilities(network);

        boolean hasInternet = capabilities != null
                && capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED);

        // فحص الاتصال فقط في هذه المرحلة.
        // لم نضف بعد أي محاولة لتغيير إعدادات الشبكة.

        return Result.success();
    }
}
