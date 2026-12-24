package dev.yuvaan.carhome;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

// Lets the launcher read active media sessions, and tells it when a Google
// Maps route starts and ends (Maps keeps a notification up for the whole trip).
public class MediaListener extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification n) {
        if (route(n)) tell(true);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification n) {
        if (route(n)) tell(false);
    }

    private static boolean route(StatusBarNotification n) {
        return HomeActivity.MAPS.equals(n.getPackageName())
                && Notification.CATEGORY_NAVIGATION.equals(n.getNotification().category);
    }

    private static void tell(boolean on) {
        HomeActivity home = HomeActivity.live;
        if (home != null) home.onRoute(on);
    }
}
