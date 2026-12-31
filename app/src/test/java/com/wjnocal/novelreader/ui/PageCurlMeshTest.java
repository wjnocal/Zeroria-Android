package com.wjnocal.novelreader.ui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PageCurlMeshTest {
    private static final float W = 1200, H = 1920, EPS = .002f;

    @Test public void flatPageAndBindingDoNotMove() {
        PageCurlMesh mesh = new PageCurlMesh();
        for (boolean spread : new boolean[] {false, true}) {
            for (float p : new float[] {0, .01f, .3f, .5f, .87f, 1f}) {
                mesh.update(W, H, spread, true, p, -.9f);
                int binding = spread ? PageCurlMesh.COLUMNS / 2 : 0;
                for (int row = 0; row <= PageCurlMesh.ROWS; row++) {
                    for (int col = 0; col <= (p == 0 ? PageCurlMesh.COLUMNS : binding); col++) {
                        int i = 2 * (row * (PageCurlMesh.COLUMNS + 1) + col);
                        assertEquals(W * col / PageCurlMesh.COLUMNS, mesh.front[i], EPS);
                        assertEquals(H * row / PageCurlMesh.ROWS, mesh.front[i + 1], EPS);
                    }
                }
            }
        }
    }

    @Test public void freeCornerFollowsThePullAndReverseLandsOnOppositeColumn() {
        PageCurlMesh mesh = new PageCurlMesh();
        for (boolean spread : new boolean[] {false, true}) {
            for (float p : new float[] {.02f, .2f, .43f, .66f, .9f, 1}) {
                mesh.update(W, H, spread, true, p, 1);
                int i = 2 * ((PageCurlMesh.ROWS + 1) * (mesh.backColumns + 1) - 1);
                assertEquals(W - (spread ? W : 2 * W) * p, mesh.back[i], EPS);
                assertTrue(mesh.back[i + 1] <= H);
                if (p == 1) assertEquals(H, mesh.back[i + 1], EPS);
            }
        }
    }

    @Test public void oppositeCornersAndDirectionsMirrorEachOther() {
        PageCurlMesh a = new PageCurlMesh(), b = new PageCurlMesh();
        for (float bias : new float[] {0, .3f, 1}) {
            a.update(W, H, true, true, .37f, bias);
            b.update(W, H, true, false, .37f, -bias);
            int count = (a.backColumns + 1) * (PageCurlMesh.ROWS + 1);
            for (int i = 0; i < count; i++) {
                int j = count - i - 1;
                assertEquals(W, a.back[2 * i] + b.back[2 * j], EPS);
                assertEquals(H, a.back[2 * i + 1] + b.back[2 * j + 1], EPS);
            }
        }
    }

    @Test public void extremeDragsAndNarrowWindowsRemainFinite() {
        PageCurlMesh mesh = new PageCurlMesh();
        for (float w : new float[] {1, 360, 2560}) {
            for (float p : new float[] {-1, 0, .0001f, .5f, .99999f, 1, 2}) {
                mesh.update(w, 420, false, false, p, -6);
                for (float value : mesh.front) assertTrue(Float.isFinite(value));
                for (float value : mesh.back) assertTrue(Float.isFinite(value));
                for (int i = 0; i < mesh.edgeSize * 2; i++) assertTrue(Float.isFinite(mesh.shadow[i]));
            }
        }
    }
}
