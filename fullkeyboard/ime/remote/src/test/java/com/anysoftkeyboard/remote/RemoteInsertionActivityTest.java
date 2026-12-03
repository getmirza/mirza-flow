package com.anysoftkeyboard.remote;

import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import androidx.test.core.app.ApplicationProvider;
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner;
import com.anysoftkeyboard.api.MediaInsertion;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowApplication;

@RunWith(AnySoftKeyboardRobolectricTestRunner.class)
public class RemoteInsertionActivityTest {

  private ShadowApplication mShadowApplication;

  @Before
  public void setup() {
    mShadowApplication =
        Shadows.shadowOf((Application) ApplicationProvider.getApplicationContext());
  }

  @Test
  public void testHappyPath() {
    ActivityController<RemoteInsertionActivity> controller =
        Robolectric.buildActivity(
            RemoteInsertionActivity.class,
            RemoteInsertionImpl.getMediaInsertRequestIntent(new String[] {"image/png"}, 123));
    controller.setup();

    final ShadowActivity shadowActivity = Shadows.shadowOf(controller.get());

    final ShadowActivity.IntentForResult activityForResult =
        shadowActivity.getNextStartedActivityForResult();
    Assert.assertTrue(activityForResult.requestCode >= 1024);
    final Intent chooserIntent = activityForResult.intent;
    Assert.assertNotNull(chooserIntent);
    Assert.assertEquals(Intent.ACTION_CHOOSER, chooserIntent.getAction());
    final Intent actualIntent = chooserIntent.getParcelableExtra(Intent.EXTRA_INTENT);
    Assert.assertNotNull(actualIntent);
    Assert.assertEquals(Intent.ACTION_PICK, actualIntent.getAction());
    Assert.assertEquals(MediaStore.Images.Media.INTERNAL_CONTENT_URI, actualIntent.getData());
    Assert.assertEquals("image/*", actualIntent.getType());

    Assert.assertEquals(0, mShadowApplication.getBroadcastIntents().size());
  }

  @Test
  public void testDoesNotRequestOnRecreate() {
    Bundle outState = new Bundle();
    outState.putInt(MediaInsertion.INTENT_MEDIA_INSERTION_REQUEST_MEDIA_REQUEST_ID_KEY, 234);
    outState.putStringArray(
        MediaInsertion.INTENT_MEDIA_INSERTION_REQUEST_MEDIA_MIMES_KEY, new String[] {"image/png"});

    ActivityController<RemoteInsertionActivity> controller =
        Robolectric.buildActivity(
            RemoteInsertionActivity.class,
            RemoteInsertionImpl.getMediaInsertRequestIntent(new String[] {"image/png"}, 123));
    controller.setup(outState);

    Assert.assertNull(Shadows.shadowOf(controller.get()).getNextStartedActivityForResult());
  }

  @Test
  public void testStoreDataInBundleOnSaveState() {
    ActivityController<RemoteInsertionActivity> controller =
        Robolectric.buildActivity(
            RemoteInsertionActivity.class,
            RemoteInsertionImpl.getMediaInsertRequestIntent(new String[] {"image/png"}, 123));
    controller.setup();

    Bundle out = new Bundle();
    controller.stop().pause().saveInstanceState(out);

    Assert.assertTrue(out.getInt("EXTERNAL_REQUEST_ID_EXTRA_KEY") >= 1024);
    Assert.assertEquals(
        123, out.getInt(MediaInsertion.INTENT_MEDIA_INSERTION_REQUEST_MEDIA_REQUEST_ID_KEY));
    Assert.assertArrayEquals(
        new String[] {"image/png"},
        out.getStringArray(MediaInsertion.INTENT_MEDIA_INSERTION_REQUEST_MEDIA_MIMES_KEY));
  }

  private ActivityController<RemoteInsertionActivity> pickerAnswers(Intent data, int resultCode) {
    ActivityController<RemoteInsertionActivity> controller =
        Robolectric.buildActivity(
            RemoteInsertionActivity.class,
            RemoteInsertionImpl.getMediaInsertRequestIntent(new String[] {"image/png"}, 123));
    controller.setup();
    final int requestCode =
        Shadows.shadowOf(controller.get()).getNextStartedActivityForResult().requestCode;
    controller.get().onActivityResult(requestCode, resultCode, data);
    return controller;
  }

  /** Mirza (wave 1 review): the reply with the picked file is sent to this app only. */
  @Test
  public void testReplyGoesToThisAppOnly() {
    final Uri picked = Uri.parse("content://media/external/images/1");
    pickerAnswers(new Intent().setData(picked), android.app.Activity.RESULT_OK);

    final Intent reply = mShadowApplication.getBroadcastIntents().get(0);
    Assert.assertEquals(
        ApplicationProvider.getApplicationContext().getPackageName(), reply.getPackage());
    Assert.assertEquals(
        picked,
        reply.getParcelableExtra(MediaInsertion.BROADCAST_INTENT_MEDIA_INSERTION_MEDIA_URI_KEY));
    Assert.assertEquals(
        123, reply.getIntExtra(MediaInsertion.BROADCAST_INTENT_MEDIA_INSERTION_REQUEST_ID_KEY, 0));
  }

  /** Mirza (wave 1 review): "OK" with no file (some pickers do this) is a cancel, not a crash. */
  @Test
  public void testOkWithoutDataIsACancel() {
    for (Intent data : new Intent[] {null, new Intent()}) {
      mShadowApplication.clearBroadcastIntents();
      pickerAnswers(data, android.app.Activity.RESULT_OK);
      final Intent reply = mShadowApplication.getBroadcastIntents().get(0);
      Assert.assertFalse(
          reply.hasExtra(MediaInsertion.BROADCAST_INTENT_MEDIA_INSERTION_MEDIA_URI_KEY));
      Assert.assertEquals(
          ApplicationProvider.getApplicationContext().getPackageName(), reply.getPackage());
    }
  }
}
