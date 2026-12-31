package com.wjnocal.novelreader.ui;

/**
 * Orthographic projection of a sheet bent around a cylinder. The front, the
 * half-circle and the flat reverse have the same tangent where they meet.
 * All distances are in viewport pixels. The binding never moves.
 */
final class PageCurlMesh {
    private static final float HALF_PI = (float) (Math.PI / 2);
    static final int COLUMNS = 112;
    static final int ROWS = 80;

    final float[] front = new float[2 * (COLUMNS + 1) * (ROWS + 1)];
    final float[] back = new float[front.length];
    // The free boundary of the lifted paper, excluding the curved fold.
    final float[] edge = new float[2 * (2 * COLUMNS + ROWS + 3)];
    final float[] shadow = new float[2 * edge.length];
    int edgeSize;
    int backColumns;
    float normalX, normalY, crestX, crestY, radius;

    /**
     * At progress 0 the sheet lies flat. At 1 the outer edge has moved by
     * twice the leaf width. A negative bias lifts the top, positive the bottom.
     */
    void update(float width, float height, boolean spread, boolean forward,
                float progress, float bias) {
        float p = Math.min(1f, Math.max(0f, progress));
        float leaf = spread ? width * .5f : width;
        float cornerX = forward ? width : 0;
        float cornerY = bias < 0 ? 0 : height;
        // Let the curl straighten as the leaf approaches the binding. Limit
        // the tilt on tall screens so the far corner follows the near one.
        float slope = Math.max(-1f, Math.min(1f, bias)) * (1 - p)
                * Math.min(.72f, .18f + .86f * leaf / height);
        float cos = 1f / (float) Math.sqrt(1 + slope * slope);
        normalX = forward ? cos : -cos;
        normalY = cos * slope;
        radius = Math.min(.132f * leaf, .17f * height) * (float) Math.sin(Math.PI * p);
        float fold = leaf * p / cos;
        float arc = HALF_PI * radius;
        float crest = radius - arc;
        crestX = cornerX - normalX * (fold - crest);
        crestY = cornerY - normalY * (fold - crest);
        backColumns = spread ? COLUMNS / 2 : COLUMNS;
        int first = forward ? COLUMNS - backColumns : 0;
        int frontIndex = 0, backIndex = 0;
        for (int row = 0; row <= ROWS; row++) {
            float y = height * row / ROWS;
            float along = fold + (y - cornerY) * normalY;
            for (int col = 0; col <= COLUMNS; col++) {
                float x = width * col / COLUMNS;
                // Signed arc length from the silhouette, before bending.
                float s = along + (x - cornerX) * normalX;
                float projection = Math.abs(s) < arc
                        ? radius * (float) Math.cos(s / radius) - arc : -Math.abs(s);
                // Collapse the hidden triangles of each face onto the crest.
                // Two ordered meshes avoid relying on the GPU's triangle order.
                float offset = (s > 0 ? crest : projection) - s;
                front[frontIndex++] = x + normalX * offset;
                front[frontIndex++] = y + normalY * offset;
                if (col >= first && col <= first + backColumns) {
                    offset = (s < 0 ? crest : projection) - s;
                    back[backIndex++] = x + normalX * offset;
                    back[backIndex++] = y + normalY * offset;
                }
            }
        }

        // Trace the exposed top, outside and bottom edges in winding order.
        edgeSize = 0;
        float lastX = 0, lastY = 0, lastS = 0;
        for (int i = 0; i <= 2 * backColumns + ROWS; i++) {
            int col = Math.min(backColumns, Math.min(i, 2 * backColumns + ROWS - i));
            int row = Math.min(ROWS, Math.max(0, i - backColumns));
            if (!forward) col = backColumns - col;
            float x = width * (first + col) / COLUMNS;
            float y = height * row / ROWS;
            float s = fold + (x - cornerX) * normalX + (y - cornerY) * normalY;
            if (i > 0 && (s > 0) != (lastS > 0)) {
                // Meet the silhouette exactly, even between mesh samples.
                float t = lastS / (lastS - s);
                edge[edgeSize++] = lastX + t * (x - lastX) + normalX * crest;
                edge[edgeSize++] = lastY + t * (y - lastY) + normalY * crest;
            }
            if (s > 0) {
                int index = 2 * (row * (backColumns + 1) + col);
                edge[edgeSize++] = back[index];
                edge[edgeSize++] = back[index + 1];
            }
            lastX = x;
            lastY = y;
            lastS = s;
        }
        // A narrow strip follows the edge. Its width tapers to zero as the
        // raised paper merges into the roll, so the shadow has no round caps.
        System.arraycopy(edge, 0, shadow, 0, edgeSize);
        for (int i = 0; i < edgeSize; i += 2) {
            int before = Math.max(0, i - 2), after = Math.min(edgeSize - 2, i + 2);
            float dx = edge[after] - edge[before], dy = edge[after + 1] - edge[before + 1];
            float depth = (crestX - edge[i]) * normalX + (crestY - edge[i + 1]) * normalY;
            float scale = Math.max(0, Math.min(radius * .64f, depth))
                    / Math.max(.001f, (float) Math.sqrt(dx * dx + dy * dy));
            if (!forward) scale = -scale;
            shadow[edgeSize + i] = edge[i] - dy * scale;
            shadow[edgeSize + i + 1] = edge[i + 1] + dx * scale;
        }
    }
}
