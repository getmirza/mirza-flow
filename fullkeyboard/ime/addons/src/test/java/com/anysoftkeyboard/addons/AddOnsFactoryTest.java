package com.anysoftkeyboard.addons;

import static androidx.test.core.app.ApplicationProvider.getApplicationContext;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.util.AttributeSet;
import androidx.annotation.StringRes;
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner;
import com.anysoftkeyboard.test.SharedPrefsHelper;
import java.util.HashSet;
import java.util.List;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AnySoftKeyboardRobolectricTestRunner.class)
public class AddOnsFactoryTest {

  /**
   * Mirza (owner, 28 Nov: "the language key needs a second tap"): a pack built into the app is also found as an
   * external add-on with another API version; each id is kept once, the later (external) one winning.
   */
  @Test
  public void testMirzaOneAddOnPerId() {
    AddOn fa = org.mockito.Mockito.mock(AddOn.class);
    AddOn en = org.mockito.Mockito.mock(AddOn.class);
    AddOn faAgain = org.mockito.Mockito.mock(AddOn.class);
    AddOn enAgain = org.mockito.Mockito.mock(AddOn.class);
    org.mockito.Mockito.when(fa.getId()).thenReturn("fa");
    org.mockito.Mockito.when(faAgain.getId()).thenReturn("fa");
    org.mockito.Mockito.when(en.getId()).thenReturn("en");
    org.mockito.Mockito.when(enAgain.getId()).thenReturn("en");
    List<AddOn> one = AddOnsFactory.oneOfEach(java.util.Arrays.asList(fa, en, enAgain, faAgain), "app");
    Assert.assertEquals(2, one.size());
    Assert.assertSame("the first id keeps its place, the later copy wins", faAgain, one.get(0));
    Assert.assertSame(enAgain, one.get(1));
  }

  /**
   * Mirza (4 Dec): a second installed build of the app (another package) has packs with the same ids. Its copy must not
   * replace this app's own pack, wherever it comes in the list; it showed an old Persian layout on the emulator.
   */
  @Test
  public void testMirzaOwnPackWinsOverAnotherPackage() {
    AddOn own = org.mockito.Mockito.mock(AddOn.class);
    AddOn ownAgain = org.mockito.Mockito.mock(AddOn.class);
    AddOn other = org.mockito.Mockito.mock(AddOn.class);
    AddOn otherOnly = org.mockito.Mockito.mock(AddOn.class);
    for (AddOn addOn : new AddOn[] {own, ownAgain, other}) org.mockito.Mockito.when(addOn.getId()).thenReturn("fa");
    org.mockito.Mockito.when(otherOnly.getId()).thenReturn("xx");
    org.mockito.Mockito.when(own.getPackageName()).thenReturn("app");
    org.mockito.Mockito.when(ownAgain.getPackageName()).thenReturn("app");
    org.mockito.Mockito.when(other.getPackageName()).thenReturn("app.other");
    org.mockito.Mockito.when(otherOnly.getPackageName()).thenReturn("app.other");
    List<AddOn> afterOwn = AddOnsFactory.oneOfEach(java.util.Arrays.asList(own, other, otherOnly), "app");
    Assert.assertEquals(2, afterOwn.size());
    Assert.assertSame(own, afterOwn.get(0));
    Assert.assertSame("a pack only the other package has still loads", otherOnly, afterOwn.get(1));
    List<AddOn> beforeOwn = AddOnsFactory.oneOfEach(java.util.Arrays.asList(other, own), "app");
    Assert.assertSame(own, beforeOwn.get(0));
    List<AddOn> between = AddOnsFactory.oneOfEach(java.util.Arrays.asList(own, other, ownAgain), "app");
    Assert.assertSame("this app's later copy still wins over its earlier one", ownAgain, between.get(0));
  }


  private static final int STABLE_THEMES_COUNT = 4;
  private static final int UNSTABLE_THEMES_COUNT = 1;

  @Test(expected = IllegalArgumentException.class)
  public void testMustSupplyPrefix() throws Exception {
    new AddOnsFactory.SingleAddOnsFactory<TestAddOn>(
        getApplicationContext(),
        SharedPrefsHelper.getSharedPreferences(),
        "ASK_KT",
        "com.anysoftkeyboard.plugin.TEST",
        "com.anysoftkeyboard.plugindata.TEST",
        "TestAddOns",
        "TestAddOn",
        "" /*empty pref-prefix*/,
        R.xml.test_add_ons,
        R.string.test_default_test_addon_id,
        true,
        true) {

      @Override
      public void setAddOnEnabled(String addOnId, boolean enabled) {}

      @Override
      protected TestAddOn createConcreteAddOn(
          Context askContext,
          Context context,
          int apiVersion,
          CharSequence prefId,
          CharSequence name,
          CharSequence description,
          boolean isHidden,
          int sortIndex,
          AttributeSet attrs) {
        return null;
      }
    };
  }

  @Test(expected = IllegalArgumentException.class)
  public void testMustSupplyBuiltInAddOnsList() throws Exception {
    new AddOnsFactory.SingleAddOnsFactory<TestAddOn>(
        getApplicationContext(),
        SharedPrefsHelper.getSharedPreferences(),
        "ASK_KT",
        "com.anysoftkeyboard.plugin.TEST",
        "com.anysoftkeyboard.plugindata.TEST",
        "TestAddOns",
        "TestAddOn",
        "test",
        0,
        R.string.test_default_test_addon_id,
        true,
        true) {

      @Override
      public void setAddOnEnabled(String addOnId, boolean enabled) {}

      @Override
      protected TestAddOn createConcreteAddOn(
          Context askContext,
          Context context,
          int apiVersion,
          CharSequence prefId,
          CharSequence name,
          CharSequence description,
          boolean isHidden,
          int sortIndex,
          AttributeSet attrs) {
        return null;
      }
    };
  }

  @Test(expected = IllegalStateException.class)
  public void testMustSupplyNoneEmptyBuiltIns() throws Exception {
    AddOnsFactory.SingleAddOnsFactory<TestAddOn> singleAddOnsFactory =
        new AddOnsFactory.SingleAddOnsFactory<>(
            getApplicationContext(),
            SharedPrefsHelper.getSharedPreferences(),
            "ASK_KT",
            "com.anysoftkeyboard.plugin.TEST",
            "com.anysoftkeyboard.plugindata.TEST",
            "TestAddOns",
            "TestAddOn",
            "test",
            R.xml.test_add_ons_empty,
            R.string.test_default_test_addon_id,
            true,
            true) {

          @Override
          public void setAddOnEnabled(String addOnId, boolean enabled) {}

          @Override
          protected TestAddOn createConcreteAddOn(
              Context askContext,
              Context context,
              int apiVersion,
              CharSequence prefId,
              CharSequence name,
              CharSequence description,
              boolean isHidden,
              int sortIndex,
              AttributeSet attrs) {
            return null;
          }
        };

    Assert.assertNotNull(singleAddOnsFactory.getAllAddOns());
  }

  @Test
  public void testGetAllAddOns() throws Exception {
    TestableAddOnsFactory factory = new TestableAddOnsFactory(true);
    List<TestAddOn> list = factory.getAllAddOns();
    Assert.assertTrue(list.size() > 0);

    HashSet<String> seenIds = new HashSet<>();
    for (AddOn addOn : list) {
      Assert.assertNotNull(addOn);
      Assert.assertFalse(seenIds.contains(addOn.getId()));
      seenIds.add(addOn.getId());
    }
  }

  @Test
  public void testFiltersDebugAddOnOnReleaseBuilds() throws Exception {
    TestableAddOnsFactory factory = new TestableAddOnsFactory(false);
    List<TestAddOn> list = factory.getAllAddOns();
    Assert.assertEquals(STABLE_THEMES_COUNT, list.size());
  }

  @Test
  public void testDoesNotFiltersDebugAddOnOnDebugBuilds() throws Exception {
    TestableAddOnsFactory factory = new TestableAddOnsFactory(true);
    List<TestAddOn> list = factory.getAllAddOns();
    // right now, we have 3 themes that are marked as dev.
    Assert.assertEquals(STABLE_THEMES_COUNT + UNSTABLE_THEMES_COUNT, list.size());
  }

  @Test
  public void testHiddenAddOnsAreNotReturned() throws Exception {
    TestableAddOnsFactory factory = new TestableAddOnsFactory(false);
    List<TestAddOn> list = factory.getAllAddOns();
    final String hiddenThemeId = "2774f99e-fb4a-49fa-b8d0-4083f762253c";
    // ensuring we can get this hidden theme by calling it specifically
    final AddOn hiddenAddOn = factory.getAddOnById(hiddenThemeId);
    Assert.assertNotNull(hiddenAddOn);
    Assert.assertEquals(hiddenThemeId, hiddenAddOn.getId());
    // ensuring the hidden theme is not in the list of all themes
    for (TestAddOn addOn : list) {
      Assert.assertNotEquals(hiddenThemeId, addOn.getId());
      Assert.assertNotSame(hiddenAddOn, addOn);
      Assert.assertNotEquals(hiddenAddOn.getId(), addOn.getId());
    }
  }

  @Test(expected = UnsupportedOperationException.class)
  public void testGetAllAddOnsReturnsUnmodifiableList() throws Exception {
    TestableAddOnsFactory factory = new TestableAddOnsFactory(true);
    List<TestAddOn> list = factory.getAllAddOns();

    list.remove(0);
  }

  @Test
  public void testOnlyOneEnabledAddOnWhenSingleSelection() throws Exception {
    TestableSingleAddOnsFactory factory = new TestableSingleAddOnsFactory();
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn initialAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(initialAddOn, factory.getEnabledAddOn());

    factory.setAddOnEnabled(factory.getAllAddOns().get(3).getId(), true);
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn secondAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(secondAddOn, factory.getEnabledAddOn());
    Assert.assertNotEquals(secondAddOn.getId(), initialAddOn.getId());

    // disabling the enabled add on should re-enabled the default
    factory.setAddOnEnabled(secondAddOn.getId(), false);
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn reEnabledAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(reEnabledAddOn, factory.getEnabledAddOn());
    Assert.assertNotEquals(secondAddOn.getId(), reEnabledAddOn.getId());
    Assert.assertEquals(initialAddOn.getId(), reEnabledAddOn.getId());

    // but disabling default does not change
    factory.setAddOnEnabled(reEnabledAddOn.getId(), false);
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn fallbackAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(fallbackAddOn, factory.getEnabledAddOn());
    Assert.assertEquals(fallbackAddOn.getId(), initialAddOn.getId());
  }

  @Test
  public void testManyEnabledAddOnWhenMultiSelection() throws Exception {
    TestableMultiAddOnsFactory factory = new TestableMultiAddOnsFactory();
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn initialAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(initialAddOn, factory.getEnabledAddOn());

    factory.setAddOnEnabled(factory.getAllAddOns().get(3).getId(), true);
    Assert.assertEquals(2, factory.getEnabledAddOns().size());
    TestAddOn firstAddOn = factory.getEnabledAddOns().get(0);
    TestAddOn secondAddOn = factory.getEnabledAddOns().get(1);
    Assert.assertSame(firstAddOn, factory.getEnabledAddOn());

    Assert.assertEquals(firstAddOn.getId(), initialAddOn.getId());
    Assert.assertEquals(secondAddOn.getId(), factory.getAllAddOns().get(3).getId());

    factory.setAddOnEnabled(secondAddOn.getId(), false);
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn enableAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(enableAddOn, factory.getEnabledAddOn());
    Assert.assertEquals(firstAddOn.getId(), enableAddOn.getId());

    // but disabling keeps the default
    factory.setAddOnEnabled(firstAddOn.getId(), false);
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn fallbackAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(fallbackAddOn, factory.getEnabledAddOn());
    Assert.assertEquals(fallbackAddOn.getId(), initialAddOn.getId());
    // and even if we try to disable, it still enabled
    factory.setAddOnEnabled(initialAddOn.getId(), false);
    Assert.assertEquals(1, factory.getEnabledAddOns().size());
    TestAddOn defaultAddOn = factory.getEnabledAddOns().get(0);
    Assert.assertSame(defaultAddOn, factory.getEnabledAddOn());
    Assert.assertEquals(defaultAddOn.getId(), initialAddOn.getId());
  }

  @Test
  public void testSetNewConfiguration() {
    TestableSingleAddOnsFactory factory = new TestableSingleAddOnsFactory();

    var originalContext = factory.getEnabledAddOn().getPackageContext();
    Assert.assertEquals(1, originalContext.getResources().getConfiguration().orientation);

    var newConfig = new Configuration(getApplicationContext().getResources().getConfiguration());
    newConfig.orientation = 2;

    AddOnsFactory.onConfigurationChanged(newConfig, factory);

    var updatedContext = factory.getEnabledAddOn().getPackageContext();
    Assert.assertEquals(2, updatedContext.getResources().getConfiguration().orientation);
    Assert.assertNotSame(originalContext, updatedContext);
  }

  public static void clearFactoryCache(AddOnsFactory<?> factory) {
    factory.clearAddOnList();
  }

  private static class TestAddOn extends AddOnImpl {
    TestAddOn(
        Context askContext,
        Context packageContext,
        int apiVersion,
        CharSequence id,
        CharSequence name,
        CharSequence description,
        boolean isHidden,
        int sortIndex) {
      super(askContext, packageContext, apiVersion, id, name, description, isHidden, sortIndex);
    }
  }

  private static class TestableAddOnsFactory extends AddOnsFactory<TestAddOn> {

    private TestableAddOnsFactory(boolean isDevBuild) {
      this(R.string.test_default_test_addon_id, isDevBuild);
    }

    private TestableAddOnsFactory(@StringRes int defaultAddOnId, boolean isDevBuild) {
      super(
          getApplicationContext(),
          SharedPrefsHelper.getSharedPreferences(),
          "ASK_KT",
          "com.anysoftkeyboard.plugin.TEST",
          "com.anysoftkeyboard.plugindata.TEST",
          "TestAddOns",
          "TestAddOn",
          "test_",
          R.xml.test_add_ons,
          defaultAddOnId,
          true,
          isDevBuild);
    }

    @Override
    public void setAddOnEnabled(String addOnId, boolean enabled) {
      SharedPreferences.Editor editor = mSharedPreferences.edit();
      setAddOnEnableValueInPrefs(editor, addOnId, enabled);
      editor.apply();
    }

    @Override
    protected TestAddOn createConcreteAddOn(
        Context askContext,
        Context context,
        int apiVersion,
        CharSequence prefId,
        CharSequence name,
        CharSequence description,
        boolean isHidden,
        int sortIndex,
        AttributeSet attrs) {
      return new TestAddOn(
          askContext, context, apiVersion, prefId, name, description, isHidden, sortIndex);
    }
  }

  private static class TestableSingleAddOnsFactory
      extends AddOnsFactory.SingleAddOnsFactory<TestAddOn> {
    protected TestableSingleAddOnsFactory() {
      super(
          getApplicationContext(),
          SharedPrefsHelper.getSharedPreferences(),
          "ASK_KT",
          "com.anysoftkeyboard.plugin.TEST",
          "com.anysoftkeyboard.plugindata.TEST",
          "TestAddOns",
          "TestAddOn",
          "test_",
          R.xml.test_add_ons,
          R.string.test_default_test_addon_id,
          true,
          true);
    }

    @Override
    protected TestAddOn createConcreteAddOn(
        Context askContext,
        Context context,
        int apiVersion,
        CharSequence prefId,
        CharSequence name,
        CharSequence description,
        boolean isHidden,
        int sortIndex,
        AttributeSet attrs) {
      return new TestAddOn(
          askContext, context, apiVersion, prefId, name, description, isHidden, sortIndex);
    }
  }

  private static class TestableMultiAddOnsFactory
      extends AddOnsFactory.MultipleAddOnsFactory<TestAddOn> {
    protected TestableMultiAddOnsFactory() {
      super(
          getApplicationContext(),
          SharedPrefsHelper.getSharedPreferences(),
          "ASK_KT",
          "com.anysoftkeyboard.plugin.TEST",
          "com.anysoftkeyboard.plugindata.TEST",
          "TestAddOns",
          "TestAddOn",
          "test_",
          R.xml.test_add_ons,
          R.string.test_default_test_addon_id,
          true,
          true);
    }

    @Override
    protected TestAddOn createConcreteAddOn(
        Context askContext,
        Context context,
        int apiVersion,
        CharSequence prefId,
        CharSequence name,
        CharSequence description,
        boolean isHidden,
        int sortIndex,
        AttributeSet attrs) {
      return new TestAddOn(
          askContext, context, apiVersion, prefId, name, description, isHidden, sortIndex);
    }
  }
}
