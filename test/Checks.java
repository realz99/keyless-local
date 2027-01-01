import app.keyless.local.speech.Packs;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.os.*;
import app.keyless.local.data.*;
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
    @Test public void pulse() throws Exception {
        var frame=new app.keyless.local.bubble.PulseFrame(app);
        var badge=new ImageView(app);
        frame.setBadge(badge);
        var lp=new FrameLayout.LayoutParams(100,100);
        lp.setMargins(12,12,12,12);
        frame.addView(badge,lp);
        int m=View.MeasureSpec.makeMeasureSpec(124,View.MeasureSpec.EXACTLY);
        frame.measure(m,m);frame.layout(0,0,124,124);
        var bitmap=android.graphics.Bitmap.createBitmap(124,124,android.graphics.Bitmap.Config.ARGB_8888);
        var c=new android.graphics.Canvas(bitmap);
        var duration=android.animation.ValueAnimator.class.getDeclaredMethod("setDurationScale",float.class);
        duration.setAccessible(true);
        duration.invoke(null,1f);
        frame.start(false);frame.setLevel(1f);frame.draw(c);
        assertTrue(badge.getScaleX()>1f);
        frame.start(true);frame.draw(c);
        assertTrue(badge.getScaleY()>1f);
        frame.stop();
        assertEquals(1f,badge.getScaleY(),0f);
        Settings.INSTANCE.set("pulse",false);
        frame.start(false);frame.setLevel(1f);frame.draw(c);
        assertEquals(1f,badge.getScaleX(),0f);
        frame.stop();bitmap.recycle();
    }
    private Application app;
    @Before public void init(){app=RuntimeEnvironment.getApplication();}
    @Test public void accessible() throws Exception {
        android.provider.Settings.Secure.putString(app.getContentResolver(),android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,"app.keyless.local.plus/app.keyless.local.bubble.KeylessService");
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
        String mic="adb shell pm grant --user current app.keyless.local.plus android.permission.RECORD_AUDIO";
        assertEquals(mic,AccessCheck.INSTANCE.adbGrants(32));
        assertEquals(mic+"\nadb shell pm grant --user current app.keyless.local.plus android.permission.POST_NOTIFICATIONS",AccessCheck.INSTANCE.adbGrants(33));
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
    public static class Contacts extends ContentProvider {
        volatile int calls;
        volatile String name="Jane Example";
        volatile String[] projection;
        volatile String filter,order;
        public boolean onCreate(){return true;}
        public android.database.Cursor query(android.net.Uri uri,String[] p,String s,String[] args,String sort){
            projection=p; filter=s+args[0];order=sort;calls++;
            var c=new android.database.MatrixCursor(p);
            for(String t:new String[]{"Alex Person",name,name.toUpperCase(),"012345678","mail@example.org"})
                c.addRow(new Object[]{t,t.equals(name)?1:0});
            return c;
        }
        public int delete(android.net.Uri u,String s,String[] a){throw new AssertionError();}
        public int update(android.net.Uri u,ContentValues v,String s,String[] a){throw new AssertionError();}
        public android.net.Uri insert(android.net.Uri u,ContentValues v){throw new AssertionError();}
        public String getType(android.net.Uri u){return null;}
    }
    private void waitForName(String name) throws Exception {
        for(int i=0;i<120;i++){
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
            if(NameBook.INSTANCE.snapshot().getList().contains(name))return;
            Thread.sleep(10);
        }
        fail(NameBook.INSTANCE.getStatus());
    }
    @Test public void permissionsAndContacts() throws Exception {
        var provider=Robolectric.buildContentProvider(Contacts.class).create("com.android.contacts").get();
        var settings=Settings.INSTANCE;
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS);
        settings.set("contacts",true);
        NameBook.INSTANCE.refresh();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0,provider.calls);
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS);
        NameBook.INSTANCE.refresh();
        waitForName("Jane Example");
        assertArrayEquals(new String[]{"data1","starred"},provider.projection);
        assertTrue(provider.filter.contains("vnd.android.cursor.item/name"));
        assertEquals("Jane Example",NameBook.INSTANCE.snapshot().getList().get(0));
        assertEquals(java.util.List.of("Jane Example","Alex Person"),NameBook.INSTANCE.snapshot().getList());
        assertTrue(Lexicon.INSTANCE.hints().contains("Jane Example"));
        assertEquals("Call Jane Example.",Lexicon.INSTANCE.correct("Call jane example."));
        assertFalse(Lexicon.INSTANCE.encode(Lexicon.INSTANCE.getEntries()).contains("Jane Example"));
        provider.name="April Rivers";
        app.getContentResolver().notifyChange(android.provider.ContactsContract.AUTHORITY_URI,null);
        waitForName("April Rivers");
        assertFalse(Lexicon.INSTANCE.hints().contains("Jane Example"));
        settings.set("contacts",false);
        NameBook.INSTANCE.refresh();
        assertTrue(NameBook.INSTANCE.snapshot().getList().isEmpty());
        assertEquals("Call april rivers.",Lexicon.INSTANCE.correct("Call april rivers."));
    }
    @Test public void dictionary() {
        var d=Lexicon.INSTANCE;
        var entry=d.difference("Open kay zolo please.","Open KXOLO please.");
        assertEquals(new Entry("KXOLO","kay zolo"),entry);
        d.save(java.util.List.of(entry,new Entry("KXOLO Labs","kay zolo labs"),new Entry("GitHub","")));
        assertEquals("Open KXOLO Labs, GitHub and KXOLO.",d.correct("Open Kay Zolo labs, github and kay zolo."));
        assertEquals("kay zoology",d.correct("kay zoology"));
        assertEquals(d.getEntries(),d.decode(d.encode(d.getEntries())));
        assertEquals(2,d.decode("Digital Ocean\nKXOLO\nkxolo").size());
        var words=new java.util.ArrayList<Entry>();
        for(int i=0;i<100;i++) words.add(new Entry("Name"+i,""));
        d.save(words);
        assertEquals(64,d.hints().size());
        assertEquals("Name99",d.correct("name99"));
    }
    @Test public void plusSettings() throws Exception {
        var ctl=Robolectric.buildActivity(MainActivity.class).setup();
        var activity=ctl.get();
        var show=MainActivity.class.getDeclaredMethod("show",int.class);
        show.setAccessible(true);
        show.invoke(activity,1);
        assertEquals(58,Settings.INSTANCE.getSize());
        assertEquals(0xfff59e0b,Settings.INSTANCE.getIdleColor());
        Settings.INSTANCE.set("size",80);
        Settings.INSTANCE.set("pulse",false);
        Settings.INSTANCE.resetAppearance();
        assertTrue(Settings.INSTANCE.getPulse());
        assertEquals(58,Settings.INSTANCE.getSize());
        show.invoke(activity,3);
        var views=new java.util.ArrayList<View>();
        activity.getWindow().getDecorView().findViewsWithText(views,"Use contact names automatically",View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        assertEquals(1,views.size());
        assertFalse(((Switch)views.get(0)).isChecked());
        views.get(0).performClick();
        assertFalse(((Switch)views.get(0)).isChecked());
        assertNotNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog());
        org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().dismiss();
        ctl.pause().stop().destroy();
    }
    @Test public void adminAndModels() {
        assertFalse(LocalAdmin.Companion.active(app));
        var intent=LocalAdmin.Companion.request(app);
        assertEquals(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN,intent.getAction());
        assertEquals(new ComponentName(app,LocalAdmin.class),intent.getParcelableExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN));
        var packs=Packs.INSTANCE;
        assertTrue(packs.of("en").getBundled());
        Settings.INSTANCE.set("developer",true);
        assertTrue(packs.of("en").getBundled());
        assertEquals("en-es-it-pt",packs.of("es").getId());
    }
}
