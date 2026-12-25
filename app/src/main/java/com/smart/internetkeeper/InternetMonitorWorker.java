
package com.smart.internetkeeper;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.telephony.TelephonyManager;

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

        for (Network network : manager.getAllNetworks()) {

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

        boolean wifiEnabled = false;
        boolean wifiStateKnown = false;

        try {
            WifiManager wifiManager =
                    (WifiManager) context.getApplicationContext()
                            .getSystemService(Context.WIFI_SERVICE);

            if (wifiManager != null) {
                wifiEnabled = wifiManager.isWifiEnabled();
                wifiStateKnown = true;
            }
        } catch (Exception ignored) {
        }

        boolean mobileDataEnabled = false;
        boolean mobileStateKnown = false;

        try {
            boolean supported = context.getPackageManager()
                    .hasSystemFeature(
                            PackageManager.FEATURE_TELEPHONY_DATA);

            if (supported) {
                TelephonyManager telephonyManager =
                        (TelephonyManager) context.getSystemService(
                                Context.TELEPHONY_SERVICE);

                if (telephonyManager != null) {
                    mobileDataEnabled =
                            telephonyManager.isDataEnabled();

                    mobileStateKnown = true;
                }
            }
        } catch (Exception ignored) {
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
                .putBoolean("wifi_enabled", wifiEnabled)
                .putBoolean("wifi_state_known", wifiStateKnown)
                .putBoolean("mobile_data_enabled", mobileDataEnabled)
                .putBoolean("mobile_data_state_known", mobileStateKnown)
                .apply();

        return Result.success();
    }
}
