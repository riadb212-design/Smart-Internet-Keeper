
package com.smart.internetkeeper;

import android.content.Context;
import android.content.SharedPreferences;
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

        Context context = getApplicationContext();

        ConnectivityManager manager =
                (ConnectivityManager) context.getSystemService(
                        Context.CONNECTIVITY_SERVICE);

        if (manager == null) {
            return Result.retry();
        }

        boolean wifiAvailable = false;
        boolean mobileAvailable = false;

        Network[] networks = manager.getAllNetworks();

        for (Network network : networks) {

            NetworkCapabilities capabilities =
                    manager.getNetworkCapabilities(network);

            if (capabilities == null) {
                continue;
            }

            boolean validated =
                    capabilities.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && capabilities.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_VALIDATED);

            if (!validated) {
                continue;
            }

            if (capabilities.hasTransport(
                    NetworkCapabilities.TRANSPORT_WIFI)) {
                wifiAvailable = true;
            }

            if (capabilities.hasTransport(
                    NetworkCapabilities.TRANSPORT_CELLULAR)) {
                mobileAvailable = true;
            }
        }

        SharedPreferences preferences =
                context.getSharedPreferences(
                        "InternetKeeperSettings",
                        Context.MODE_PRIVATE);

        preferences.edit()
                .putBoolean("wifi_internet_available", wifiAvailable)
                .putBoolean("mobile_internet_available", mobileAvailable)
                .putBoolean(
                        "any_internet_available",
                        wifiAvailable || mobileAvailable)
                .apply();

        return Result.success();
    }
}
