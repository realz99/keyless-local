import android.Manifest;
import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import app.keyless.local.*;
import app.keyless.local.bubble.KeylessService;
import java.lang.reflect.Method;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,35},application=KeylessApp.class)
public class Checks {
    private Application app;
    @Before public void init(){app=RuntimeEnvironment.getApplication();}
    @Test public void accessible() throws Exception {
        Settings.Secure.putString(app.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,"app.keyless.local/.bubble.KeylessService");
        assertTrue(AccessCheck.INSTANCE.status(app).startsWith("Selected"));
        var ctl=Robolectric.buildService(KeylessService.class).create();
        var svc=ctl.get();
        Method m=KeylessService.class.getDeclaredMethod("onServiceConnected");
        m.setAccessible(true);m.invoke(svc);m.invoke(svc);
        assertEquals("Connected",AccessCheck.INSTANCE.status(app));
        assertTrue(AccessCheck.INSTANCE.report(app).contains("Accessibility · Connected"));
        ctl.destroy();
        assertTrue(AccessCheck.INSTANCE.status(app).startsWith("Selected"));
    }
    @Test public void ready() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS);
        NotificationManager nm=app.getSystemService(NotificationManager.class);
        shadowOf(nm).setNotificationsEnabled(true);
        var ctl=Robolectric.buildService(ReadyService.class).create();
        var svc=ctl.get();
        assertEquals(Service.START_STICKY,svc.onStartCommand(new Intent(),0,1));
        assertTrue(ReadyService.Companion.getActive());
        var note=shadowOf(nm).getNotification(812);
        assertNotNull(note);
        assertTrue((note.flags & Notification.FLAG_ONGOING_EVENT)!=0);
        assertEquals("Stop Always ready",note.actions[0].title);
        ReadyService.Companion.microphone(true);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Microphone in use for dictation",shadowOf(nm).getNotification(812).extras.getString(Notification.EXTRA_TEXT));
        ReadyService.Companion.microphone(false);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(shadowOf(nm).getNotification(812).extras.getString(Notification.EXTRA_TEXT).contains("in use"));
        assertEquals(Service.START_NOT_STICKY,svc.onStartCommand(new Intent("stop"),0,2));
        ctl.destroy();
        assertFalse(ReadyService.Companion.getActive());
    }
    @Test public void blockedNotifications() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        shadowOf(app.getSystemService(NotificationManager.class)).setNotificationsEnabled(false);
        var ctl=Robolectric.buildService(ReadyService.class).create();
        assertEquals(Service.START_NOT_STICKY,ctl.get().onStartCommand(new Intent(),0,1));
        assertFalse(ReadyService.Companion.getActive());
        ctl.destroy();
    }
    @Test public void adbGrants() {
        String mic="adb shell pm grant --user current app.keyless.local android.permission.RECORD_AUDIO";
        assertEquals(mic,AccessCheck.INSTANCE.adbGrants(32));
        assertEquals(mic+"\nadb shell pm grant --user current app.keyless.local android.permission.POST_NOTIFICATIONS",AccessCheck.INSTANCE.adbGrants(33));
    }
    @Test public void noMic() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        var ctl=Robolectric.buildService(ReadyService.class).create();
        assertEquals(Service.START_NOT_STICKY,ctl.get().onStartCommand(new Intent(),0,1));
        assertFalse(ReadyService.Companion.getActive());
        ctl.destroy();
    }
    @Test public void home() {
        var ctl=Robolectric.buildActivity(MainActivity.class).setup();
        var activity=ctl.get();
        var views=new java.util.ArrayList<View>();
        activity.getWindow().getDecorView().findViewsWithText(views,"Always ready",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        assertEquals(1,views.size());
        assertFalse(((Switch)views.get(0)).isChecked());
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS);
        shadowOf(app.getSystemService(NotificationManager.class)).setNotificationsEnabled(true);
        views.get(0).performClick();
        assertEquals(new ComponentName(activity,ReadyService.class),shadowOf(app).getNextStartedService().getComponent());
        ctl.pause().stop().destroy();
    }
    @Test public void keyboard(){
        var ctl=Robolectric.buildService(VoiceKeyboard.class).create();
        assertNotNull(ctl.get().onCreateInputView());
        ctl.destroy();
    }
}
