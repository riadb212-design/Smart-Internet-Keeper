private void waitForPanelReady() {

    if (!isMonitoringEnabled()) {
        closeQuickSettings();
        return;
    }

    if (!panelOpenedByApp
            || !waitingForConnection
            || networkSettingsStarted) {
        return;
    }

    AccessibilityNodeInfo root = getRootInActiveWindow();

    // نعطي النظام وقتاً إضافياً لإظهار لوحة الاتصال
    // حتى عندما تكون الشاشة قد أُوقظت للتو.
    if (root == null && panelReadyAttempts < MAX_PANEL_READY_ATTEMPTS) {

        panelReadyAttempts++;

        handler.postDelayed(
                panelWaitRunnable,
                PANEL_READY_RETRY
        );

        return;
    }

    // لا نشترط العثور على مفتاح Wi-Fi هنا.
    // نبدأ مباشرةً بنفس تسلسل التفعيل الذي ينجح
    // عندما تكون الشاشة مضاءة.
    networkSettingsStarted = true;

    handler.removeCallbacks(panelWaitRunnable);

    applyNetworkSettings();
}
