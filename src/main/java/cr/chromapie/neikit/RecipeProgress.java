package cr.chromapie.neikit;

import java.util.concurrent.TimeUnit;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

final class RecipeProgress {
    private static final long DEFAULT_ANIMATION = TimeUnit.MILLISECONDS.toNanos(200);
    private static final long MIN_ANIMATION = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long MAX_ANIMATION = TimeUnit.MILLISECONDS.toNanos(500);
    private static final int FILL_COLOR = 0x55799B;
    private static final int FILL_ALPHA = 0x64;

    private double start;
    private double target;
    private long sampledAt;
    private long animation = DEFAULT_ANIMATION;
    private boolean running;

    void update(double fraction, boolean running, long now) {
        if (fraction == target && running == this.running) return;
        // Animate between confirmed values and hold the last received value when the machine stalls.
        start = running && fraction >= target ? fraction(now) : fraction;
        target = fraction;
        if (sampledAt != 0) animation = Math.max(MIN_ANIMATION, Math.min(MAX_ANIMATION, now - sampledAt));
        sampledAt = now;
        this.running = running;
    }

    double fraction(long now) {
        double time = Math.max(0, Math.min(1, (double) (now - sampledAt) / animation));
        return start + (target - start) * time;
    }

    void draw(int left, int top, int width, int height, long now) {
        double right = left + width * fraction(now);
        if (right <= left) return;
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            Tessellator tessellator = Tessellator.instance;
            tessellator.startDrawingQuads();
            tessellator.setColorRGBA_I(FILL_COLOR, FILL_ALPHA);
            tessellator.addVertex(right, top, 0);
            tessellator.addVertex(left, top, 0);
            tessellator.addVertex(left, top + height, 0);
            tessellator.addVertex(right, top + height, 0);
            tessellator.draw();
        } finally {
            GL11.glPopAttrib();
        }
    }
}
