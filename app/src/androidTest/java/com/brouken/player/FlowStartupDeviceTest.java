package com.brouken.player;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.view.View;

import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FlowStartupDeviceTest {
    @Test
    public void solidPaletteSupportsContrastEvenAfterNestedBlends() {
        for (int base : new int[]{0xff15141c, 0xfffaf8ff, Color.BLACK}) {
            int background = FlowDesign.blendSurface(base, 0xffff8855, .04f);
            assertEquals(255, Color.alpha(background));
            for (float ratio : new float[]{.08f, .11f, .084f, .27f, .09f, .033f, .055f}) {
                int surface = FlowDesign.blendSurface(background, 0xfff6f2ff, ratio);
                assertEquals(255, Color.alpha(surface));
                assertTrue(ColorUtils.calculateContrast(FlowDesign.on(surface), surface) >= 4.5);
            }
        }
        assertEquals(Color.WHITE, FlowDesign.on(0xfe342f34));
        assertEquals(Color.BLACK, FlowDesign.on(0xfefaf8ff));
    }

    @Test
    public void libraryFirstLaunchAndRecreationRenderContent() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent = new Intent(context, FlowLibraryActivity.class).putExtra("launcher", true);
        try (ActivityScenario<FlowLibraryActivity> scenario = ActivityScenario.launch(intent)) {
            scenario.onActivity(FlowStartupDeviceTest::checkContent);
            scenario.recreate();
            scenario.onActivity(FlowStartupDeviceTest::checkContent);
        }
    }

    private static void checkContent(FlowLibraryActivity activity) {
        View content = activity.findViewById(android.R.id.content);
        assertTrue(content.isShown());
        assertTrue(content instanceof android.view.ViewGroup);
        assertTrue(((android.view.ViewGroup) content).getChildCount() > 0);
    }
}
