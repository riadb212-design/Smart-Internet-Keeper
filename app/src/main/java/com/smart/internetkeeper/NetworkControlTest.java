
package com.smart.internetkeeper;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.telephony.TelephonyManager;
import android.content.SharedPreferences;

public class NetworkControlTest {

    public static void test(Context context) {

        boolean wifiAttempted = false;
        boolean wifiAccepted = false;

        boolean mobileAttempted = false;
        boolean mobileAccepted = false;

        String wifiResult = "NOT_TESTED";
        String mobileResult = "NOT_TESTED";

        try {
            WifiManager wifiManager =
                    (WifiManager) context.getApplicationContext()
                            .getSystemService(Context.WIFI_SERVICE);

            if (wifiManager != null) {
                wifiAttempted = true;

                wifiAccepted =
                        wifiManager.setWifiEnabled(true);

                wifiResult = wifiAccepted
                        ? "ACCEPTED"
                        : "REJECTED";
            }

        } catch (SecurityException e) {
            wifiResult = "PERMISSION_DENIED";
        } catch (Exception e) {
            wifiResult = "ERROR";
        }

        try {
            TelephonyManager telephonyManager =
                    (TelephonyManager) context.getSystemService(
                            Context.TELEPHONY_SERVICE);

            if (telephonyManager != null) {
                mobileAttempted = true;

                telephonyManager.setDataEnabled(true);

                mobileAccepted = true;
                mobileResult = "ACCEPTED";
            }

        } catch (SecurityException e) {
            mobileResult = "PERMISSION_DENIED";
        } catch (Exception e) {
            mobileResult = "ERROR";
        }

        SharedPreferences preferences =
                context.getSharedPreferences(
                        "InternetKeeperSettings",
                        Context.MODE_PRIVATE);

        preferences.edit()
                .putBoolean("wifi_test_attempted", wifiAttempted)
                .putBoolean("wifi_test_accepted", wifiAccepted)
                .putString("wifi_test_result", wifiResult)
                .putBoolean("mobile_test_attempted", mobileAttempted)
                .putBoolean("mobile_test_accepted", mobileAccepted)
                .putString("mobile_test_result", mobileResult)
                .apply();
    }
}
