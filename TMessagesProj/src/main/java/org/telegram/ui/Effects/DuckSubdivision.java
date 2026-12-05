package org.telegram.ui.Effects;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;

/**
 * Catmull-Clark subdivision for the official gift duck control cage.
 * Telegram's renderer uses OpenSubdiv; this is a compact Java equivalent for
 * GLES2: it refines positions, face-varying UVs and skinning weights, then
 * triangulates the resulting quads. Boundary vertices use the edge-and-corner
 * rule, matching GIFT_subdivision's boundary=edgeAndCorner.
 */
final class DuckSubdivision {

    static final class Mesh {
        float[] pos;      // 3 * V
        float[] uv;       // 2 * V
        float[] joints;   // 4 * V
        float[] weights;  // 4 * V
        int[][] faces;    // polygon vertex indices
    }

    private static final int MAX_JOINTS = 32;

    private static long edgeKey(int a, int b) {
        int lo = Math.min(a, b), hi = Math.max(a, b);
        return ((long) lo << 32) | (hi & 0xffffffffL);
    }

    /** Triangulate a polygon mesh with a fan per face. */
    static int[] triangulate(int[][] faces) {
        int count = 0;
        for (int[] f : faces) count += Math.max(0, f.length - 2) * 3;
        int[] out = new int[count];
        int p = 0;
        for (int[] f : faces) {
            for (int k = 1; k < f.length - 1; k++) {
                out[p++] = f[0];
                out[p++] = f[k];
                out[p++] = f[k + 1];
            }
        }
        return out;
    }

    /** One level of Catmull-Clark refinement. */
    static Mesh refine(Mesh m) {
        int V = m.pos.length / 3;
        int F = m.faces.length;

        // ---- collect edges and their adjacent faces ----
        HashMap<Long, Integer> edgeIndex = new HashMap<>();
        ArrayList<int[]> edgeVerts = new ArrayList<>();
        ArrayList<int[]> edgeAdj = new ArrayList<>();  // up to two face indices
        int[][] faceEdges = new int[F][];
        for (int fi = 0; fi < F; fi++) {
            int[] f = m.faces[fi];
            faceEdges[fi] = new int[f.length];
            for (int i = 0; i < f.length; i++) {
                int a = f[i], b = f[(i + 1) % f.length];
                long key = edgeKey(a, b);
                Integer ei = edgeIndex.get(key);
                if (ei == null) {
                    ei = edgeVerts.size();
                    edgeIndex.put(key, ei);
                    edgeVerts.add(new int[]{a, b});
                    edgeAdj.add(new int[]{-1, -1});
                }
                int[] adj = edgeAdj.get(ei);
                if (adj[0] == -1) adj[0] = fi;
                else if (adj[1] == -1 && adj[0] != fi) adj[1] = fi;
                faceEdges[fi][i] = ei;
            }
        }
        int E = edgeVerts.size();

        // ---- per-vertex attribute vectors: uv + joint weights ----
        float[][] attr = new float[V][];
        for (int v = 0; v < V; v++) {
            float[] a = new float[2 + MAX_JOINTS];
            a[0] = m.uv[v * 2];
            a[1] = m.uv[v * 2 + 1];
            for (int k = 0; k < 4; k++) {
                int j = (int) m.joints[v * 4 + k];
                float w = m.weights[v * 4 + k];
                if (j >= 0 && j < MAX_JOINTS && w > 0) a[2 + j] += w;
            }
            attr[v] = a;
        }

        // ---- face points ----
        float[][] facePt = new float[F][];      // xyz
        float[][] faceAttr = new float[F][];
        for (int fi = 0; fi < F; fi++) {
            int[] f = m.faces[fi];
            float[] p = new float[3];
            float[] a = new float[2 + MAX_JOINTS];
            for (int v : f) {
                p[0] += m.pos[v * 3]; p[1] += m.pos[v * 3 + 1]; p[2] += m.pos[v * 3 + 2];
                float[] av = attr[v];
                for (int k = 0; k < a.length; k++) a[k] += av[k];
            }
            float inv = 1f / f.length;
            for (int k = 0; k < 3; k++) p[k] *= inv;
            for (int k = 0; k < a.length; k++) a[k] *= inv;
            facePt[fi] = p;
            faceAttr[fi] = a;
        }

        // ---- edge points ----
        float[][] edgePt = new float[E][];
        float[][] edgeAttr = new float[E][];
        for (int ei = 0; ei < E; ei++) {
            int a = edgeVerts.get(ei)[0], b = edgeVerts.get(ei)[1];
            int[] adj = edgeAdj.get(ei);
            boolean interior = adj[1] >= 0;
            float[] p = new float[3];
            float[] at = new float[2 + MAX_JOINTS];
            for (int k = 0; k < 3; k++) p[k] = m.pos[a * 3 + k] + m.pos[b * 3 + k];
            for (int k = 0; k < at.length; k++) at[k] = attr[a][k] + attr[b][k];
            if (interior) {
                float[] f1 = facePt[adj[0]], f2 = facePt[adj[1]];
                float[] a1 = faceAttr[adj[0]], a2 = faceAttr[adj[1]];
                for (int k = 0; k < 3; k++) p[k] += f1[k] + f2[k];
                for (int k = 0; k < at.length; k++) at[k] += a1[k] + a2[k];
                for (int k = 0; k < 3; k++) p[k] *= 0.25f;
                for (int k = 0; k < at.length; k++) at[k] *= 0.25f;
            } else {
                for (int k = 0; k < 3; k++) p[k] *= 0.5f;
                for (int k = 0; k < at.length; k++) at[k] *= 0.5f;
            }
            edgePt[ei] = p;
            edgeAttr[ei] = at;
        }

        // ---- vertex points + adjacency ----
        ArrayList<Integer>[] vFaces = new ArrayList[V];
        ArrayList<Integer>[] vEdges = new ArrayList[V];
        for (int v = 0; v < V; v++) { vFaces[v] = new ArrayList<>(); vEdges[v] = new ArrayList<>(); }
        for (int fi = 0; fi < F; fi++) for (int v : m.faces[fi]) vFaces[v].add(fi);
        for (int ei = 0; ei < E; ei++) {
            vEdges[edgeVerts.get(ei)[0]].add(ei);
            vEdges[edgeVerts.get(ei)[1]].add(ei);
        }
        float[][] vertexPt = new float[V][];
        float[][] vertexAttr = new float[V][];
        for (int v = 0; v < V; v++) {
            boolean boundary = false;
            for (int ei : vEdges[v]) if (edgeAdj.get(ei)[1] < 0) { boundary = true; break; }
            if (boundary) {
                vertexPt[v] = new float[]{m.pos[v * 3], m.pos[v * 3 + 1], m.pos[v * 3 + 2]};
                vertexAttr[v] = attr[v].clone();
                continue;
            }
            int n = vEdges[v].size();
            float[] p = new float[3];
            float[] a = new float[2 + MAX_JOINTS];
            float[] fAvg = new float[3], fAttr = new float[2 + MAX_JOINTS];
            for (int fi : vFaces[v]) {
                for (int k = 0; k < 3; k++) fAvg[k] += facePt[fi][k];
                for (int k = 0; k < fAttr.length; k++) fAttr[k] += faceAttr[fi][k];
            }
            float nf = Math.max(1, vFaces[v].size());
            for (int k = 0; k < 3; k++) fAvg[k] /= nf;
            for (int k = 0; k < fAttr.length; k++) fAttr[k] /= nf;
            float[] rAvg = new float[3], rAttr = new float[2 + MAX_JOINTS];
            for (int ei : vEdges[v]) {
                int[] ev = edgeVerts.get(ei);
                int other = ev[0] == v ? ev[1] : ev[0];
                for (int k = 0; k < 3; k++) rAvg[k] += (m.pos[v * 3 + k] + m.pos[other * 3 + k]) * 0.5f;
                for (int k = 0; k < rAttr.length; k++) rAttr[k] += (attr[v][k] + attr[other][k]) * 0.5f;
            }
            // rAvg/rAttr are sums of edge midpoints - divide by valence to get R.
            float invN = 1f / n;
            for (int k = 0; k < 3; k++) rAvg[k] *= invN;
            for (int k = 0; k < rAttr.length; k++) rAttr[k] *= invN;
            // Standard Catmull-Clark: (F + 2R + (n-3)V) / n.
            for (int k = 0; k < 3; k++) p[k] = (fAvg[k] + 2f * rAvg[k] + (n - 3f) * m.pos[v * 3 + k]) / n;
            for (int k = 0; k < attr[v].length; k++) a[k] = (fAttr[k] + 2f * rAttr[k] + (n - 3f) * attr[v][k]) / n;
            vertexPt[v] = p;
            vertexAttr[v] = a;
        }

        // ---- assemble refined mesh ----
        Mesh out = new Mesh();
        int NV = V + F + E;
        out.pos = new float[NV * 3];
        out.uv = new float[NV * 2];
        out.joints = new float[NV * 4];
        out.weights = new float[NV * 4];

        int[] topJ = new int[4];
        float[] topW = new float[4];
        for (int v = 0; v < V; v++) writeVertex(out, v, vertexPt[v], vertexAttr[v], topJ, topW);
        for (int fi = 0; fi < F; fi++) writeVertex(out, V + fi, facePt[fi], faceAttr[fi], topJ, topW);
        for (int ei = 0; ei < E; ei++) writeVertex(out, V + F + ei, edgePt[ei], edgeAttr[ei], topJ, topW);

        int[][] newFaces = new int[F][];
        for (int fi = 0; fi < F; fi++) {
            int[] f = m.faces[fi];
            int n = f.length;
            int[] q = new int[n * 4];
            for (int i = 0; i < n; i++) {
                int prev = (i - 1 + n) % n, next = (i + 1) % n;
                q[i * 4] = f[i];
                q[i * 4 + 1] = V + F + faceEdges[fi][i];             // edge to next
                q[i * 4 + 2] = V + fi;                                // face point
                q[i * 4 + 3] = V + F + faceEdges[fi][prev];           // edge from prev
            }
            newFaces[fi] = q;
        }
        out.faces = newFaces;
        return out;
    }

    private static void writeVertex(Mesh out, int idx, float[] p, float[] a, int[] topJ, float[] topW) {
        out.pos[idx * 3] = p[0]; out.pos[idx * 3 + 1] = p[1]; out.pos[idx * 3 + 2] = p[2];
        out.uv[idx * 2] = a[0]; out.uv[idx * 2 + 1] = a[1];
        Arrays.fill(topJ, 0); Arrays.fill(topW, 0);
        for (int j = 0; j < MAX_JOINTS; j++) {
            float w = a[2 + j];
            if (w <= 0) continue;
            int slot = -1;
            for (int k = 0; k < 4; k++) if (w > topW[k]) { slot = k; break; }
            if (slot < 0) continue;
            for (int k = 3; k > slot; k--) { topW[k] = topW[k - 1]; topJ[k] = topJ[k - 1]; }
            topW[slot] = w; topJ[slot] = j;
        }
        float sum = topW[0] + topW[1] + topW[2] + topW[3];
        if (sum < 1e-6f) { topJ[0] = 0; topW[0] = 1f; sum = 1f; }
        for (int k = 0; k < 4; k++) {
            out.joints[idx * 4 + k] = topJ[k];
            out.weights[idx * 4 + k] = topW[k] / sum;
        }
    }
}
