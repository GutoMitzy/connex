package dev.connex.pad;

final class Mapping {
    static int stick(float value, float min, float max, float flat, boolean invert) {
        if (!(max > min)) return 0;
        float center = (min+max)/2f;
        float span = (max-min)/2f;
        float dead = Math.min(.95f, Math.max(.04f, flat/span));
        float v = Math.max(-1f, Math.min(1f, (value-center)/span));
        v = Math.copySign(Math.max(0f, (Math.abs(v)-dead)/(1f-dead)), v);
        if (invert) v = -v;
        return Math.round(v*(v < 0 ? 32768 : 32767));
    }

    static int trigger(float value, float min, float max) {
        if (!(max > min)) return 0;
        return Math.round(255*Math.min(1f, Math.max(0f, (value-min)/(max-min))));
    }

    static int hat(float x, float y) {
        return (x < -.5 ? 4 : x > .5 ? 8 : 0) | (y < -.5 ? 1 : y > .5 ? 2 : 0);
    }
}
