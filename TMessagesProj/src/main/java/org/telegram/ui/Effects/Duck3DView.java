package org.telegram.ui.Effects;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;

import org.telegram.messenger.ApplicationLoader;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashMap;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Renders the official Telegram gift-catalog 3D duck (catalog_classic) with
 * GLES2: glTF-GLB loading of the control cage (fan triangulation, per-corner
 * UVs), skeletal animation from GIFT_animation_binding clips and embedded
 * textures from the materials GLB.
 */
public final class Duck3DView extends GLSurfaceView {

    private final Renderer3D renderer = new Renderer3D();

    public static boolean assetsAvailable() {
        try {
            InputStream is = ApplicationLoader.applicationContext.getAssets().open("duck3d/duck.model.glb");
            is.close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public Duck3DView(Context context) {
        super(context);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        getHolder().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        setZOrderMediaOverlay(true);
        setRenderer(renderer);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }

    public void playWave() {
        queueEvent(renderer::startWave);
    }

    private static final class Renderer3D implements GLSurfaceView.Renderer {

        private static final class MeshPart {
            FloatBuffer positions, normals, uvs, joints, weights;
            ShortBuffer indices;
            int indexCount;
            int tex = 0;
            float[] color = {1f, 1f, 1f, 1f};
            boolean skinned;
        }

        private static final class NodeRef {
            int node;
            String meshKey;
            NodeRef(int n, String k) { node = n; meshKey = k; }

            @Override
            public boolean equals(Object o) {
                return o instanceof NodeRef && ((NodeRef) o).node == node && ((NodeRef) o).meshKey.equals(meshKey);
            }

            @Override
            public int hashCode() {
                return node * 31 + meshKey.hashCode();
            }
        }

        private static final class Node {
            String name;
            int parent = -1;
            ArrayList<Integer> children = new ArrayList<>();
            float[] translation, rotation, scale;
            final float[] baseTranslation, baseRotation, baseScale;
            int mesh = -1;
            String meshSlot = "";
            final float[] local = new float[16];
            final float[] world = new float[16];
            boolean worldDone;

            Node(float[] t, float[] r, float[] s) {
                translation = baseTranslation = t;
                rotation = baseRotation = r;
                scale = baseScale = s;
            }
        }

        private static final class Channel {
            int node;
            int path; // 0 translation, 1 rotation, 2 scale
            float[] times, values;
            int components;
        }

        private byte[] bin;
        private int[] viewOffsets;
        private final ArrayList<int[]> accessorMeta = new ArrayList<>(); // bufferView, byteOffset, componentType, count, comps

        private final ArrayList<Node> nodes = new ArrayList<>();
        private final HashMap<String, Integer> nodeByName = new HashMap<>();
        private final ArrayList<MeshPart> parts = new ArrayList<>();
        private final ArrayList<NodeRef> partNodes = new ArrayList<>();
        private final ArrayList<Integer> skinJoints = new ArrayList<>();
        private float[] inverseBind;
        private final float[] jointMats = new float[16 * 32];

        private ArrayList<Channel> waveChannels;
        private float waveDuration;
        private float waveClock = -1f;
        private float idleClock;

        private int program;
        private int uVP, uJoint, uTex, uLight, uColor, uUseTex;
        private int aPos, aNormal, aUV, aJoint, aWeight;

        private final float[] proj = new float[16];
        private final float[] view = new float[16];
        private final float[] vp = new float[16];

        private static byte[] readAll(InputStream in) throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }

        private static byte[] slice(byte[] src, int off, int len) {
            byte[] out = new byte[len];
            System.arraycopy(src, off, out, 0, len);
            return out;
        }

        private static int readInt(byte[] b, int off) {
            return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
        }

        private static int comps(String type) {
            switch (type) {
                case "SCALAR": return 1;
                case "VEC2": return 2;
                case "VEC3": return 3;
                case "VEC4": return 4;
                case "MAT4": return 16;
                default: return 1;
            }
        }

        private void setBin(byte[] binData, int[] viewOffs) {
            bin = binData;
            viewOffsets = viewOffs;
        }

        private void readAccessors(String json) throws Exception {
            accessorMeta.clear();
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONArray accs = root.getJSONArray("accessors");
            org.json.JSONArray views = root.getJSONArray("bufferViews");
            for (int i = 0; i < accs.length(); i++) {
                org.json.JSONObject a = accs.getJSONObject(i);
                int bv = a.getInt("bufferView");
                int bo = views.getJSONObject(bv).optInt("byteOffset", 0) + (a.has("byteOffset") ? a.getInt("byteOffset") : 0);
                int ct = a.getInt("componentType");
                int count = a.getInt("count");
                int comps = comps(a.getString("type"));
                accessorMeta.add(new int[]{bv, bo, ct, count, comps});
            }
        }

        private float[] readFloats(int acc) {
            int[] m = accessorMeta.get(acc);
            float[] out = new float[m[3] * m[4]];
            ByteBuffer bb = ByteBuffer.wrap(bin);
            bb.order(ByteOrder.nativeOrder());
            bb.position(m[1]);
            for (int i = 0; i < out.length; i++) out[i] = bb.getFloat();
            return out;
        }

        private int[] readInts(int acc) {
            int[] m = accessorMeta.get(acc);
            int[] out = new int[m[3] * m[4]];
            ByteBuffer bb = ByteBuffer.wrap(bin);
            bb.order(ByteOrder.nativeOrder());
            bb.position(m[1]);
            for (int i = 0; i < out.length; i++) {
                out[i] = m[2] == 5123 ? (bb.getShort() & 0xFFFF) : m[2] == 5121 ? (bb.get() & 0xFF) : bb.getInt();
            }
            return out;
        }

        private static float[] jVec(org.json.JSONObject n, String key) {
            if (!n.has(key)) return null;
            org.json.JSONArray v = n.optJSONArray(key);
            if (v == null) return null;
            float[] out = new float[v.length()];
            for (int i = 0; i < out.length; i++) out[i] = (float) v.optDouble(i, 0);
            return out;
        }

        private void loadModel() throws Exception {
            Context ctx = ApplicationLoader.applicationContext;
            byte[] modelFile = readAll(ctx.getAssets().open("duck3d/duck.model.glb"));
            int jl = readInt(modelFile, 12);
            String json = new String(modelFile, 20, jl, "UTF-8");
            org.json.JSONObject root = new org.json.JSONObject(json);
            setBin(slice(modelFile, 20 + jl + 8, readInt(modelFile, 20 + jl)), viewArray(root.getJSONArray("bufferViews")));
            readAccessors(json);

            // skin
            org.json.JSONArray skins = root.optJSONArray("skins");
            if (skins != null && skins.length() > 0) {
                org.json.JSONObject s = skins.getJSONObject(0);
                org.json.JSONArray joints = s.getJSONArray("joints");
                for (int i = 0; i < joints.length(); i++) skinJoints.add(joints.getInt(i));
                int ibmAcc = s.getInt("inverseBindMatrices");
                int[] m = accessorMeta.get(ibmAcc);
                inverseBind = new float[skinJoints.size() * 16];
                ByteBuffer bb = ByteBuffer.wrap(bin);
                bb.order(ByteOrder.nativeOrder());
                bb.position(m[1]);
                for (int i = 0; i < inverseBind.length; i++) inverseBind[i] = bb.getFloat();
            }

            // nodes
            org.json.JSONArray nds = root.getJSONArray("nodes");
            for (int i = 0; i < nds.length(); i++) {
                org.json.JSONObject n = nds.getJSONObject(i);
                Node node = new Node(jVec(n, "translation"), jVec(n, "rotation"), jVec(n, "scale"));
                node.name = n.optString("name", "node" + i);
                node.mesh = n.has("mesh") ? n.getInt("mesh") : -1;
                org.json.JSONArray ch = n.optJSONArray("children");
                if (ch != null) for (int c = 0; c < ch.length(); c++) node.children.add(ch.getInt(c));
                nodes.add(node);
                nodeByName.put(node.name, i);
            }
            for (int i = 0; i < nodes.size(); i++) {
                org.json.JSONObject n = nds.getJSONObject(i);
                org.json.JSONArray ch = n.optJSONArray("children");
                if (ch != null) for (int c = 0; c < ch.length(); c++) nodes.get(ch.getInt(c)).parent = i;
            }

            // meshes
            org.json.JSONArray meshes = root.getJSONArray("meshes");
            HashMap<String, MeshPart> partBySlot = new HashMap<>();
            HashMap<Integer, float[]> meshUV = new HashMap<>();
            HashMap<Integer, int[]> meshTri = new HashMap<>();
            for (int mi = 0; mi < meshes.length(); mi++) {
                org.json.JSONObject prim = meshes.getJSONObject(mi).getJSONArray("primitives").getJSONObject(0);
                org.json.JSONObject attrs = prim.getJSONObject("attributes");
                float[] pos = readFloats(attrs.getInt("POSITION"));
                float[] uv;
                int[] tris;
                float[] jointsAttr = null;
                float[] weightsAttr = null;
                if (prim.has("extensions") && prim.getJSONObject("extensions").has("GIFT_subdivision")) {
                    org.json.JSONObject sd = prim.getJSONObject("extensions").getJSONObject("GIFT_subdivision");
                    // At least 2 levels are needed to remove the visible
                    // low-poly facets on the companion duck.
                    int level = Math.max(2, sd.optInt("level", 1));
                    int[] faceSizes = readInts(sd.getInt("faceSizes"));
                    int[] faceIdx = readInts(sd.getInt("faceIndices"));
                    int[] uvIdx = readInts(sd.getInt("uvIndices"));
                    float[] uvVals = readFloats(sd.getInt("uvValues"));

                    // Average the per-corner UVs onto the control vertices (seams are
                    // smoothed, which is acceptable for the solid gift colours).
                    int vc = pos.length / 3;
                    uv = new float[vc * 2];
                    int[] cnt = new int[vc];
                    for (int c = 0; c < faceIdx.length; c++) {
                        int v = faceIdx[c];
                        uv[v * 2] += uvVals[uvIdx[c] * 2];
                        uv[v * 2 + 1] += uvVals[uvIdx[c] * 2 + 1];
                        cnt[v]++;
                    }
                    for (int v = 0; v < vc; v++) {
                        if (cnt[v] > 0) { uv[v * 2] /= cnt[v]; uv[v * 2 + 1] /= cnt[v]; }
                    }

                    // Collect skinning attributes in the renderer's compact form.
                    float[] j0 = attrs.has("JOINTS_0") ? readFloats(attrs.getInt("JOINTS_0")) : null;
                    float[] w0 = attrs.has("WEIGHTS_0") ? readFloats(attrs.getInt("WEIGHTS_0")) : null;
                    float[] j1 = attrs.has("JOINTS_1") ? readFloats(attrs.getInt("JOINTS_1")) : null;
                    float[] w1 = attrs.has("WEIGHTS_1") ? readFloats(attrs.getInt("WEIGHTS_1")) : null;

                    DuckSubdivision.Mesh cage = new DuckSubdivision.Mesh();
                    cage.pos = pos;
                    cage.uv = uv;
                    cage.joints = new float[vc * 4];
                    cage.weights = new float[vc * 4];
                    for (int v = 0; v < vc; v++) {
                        int n = 0;
                        if (j0 != null && w0 != null) {
                            for (int k = 0; k < 4 && n < 4; k++) {
                                cage.joints[v * 4 + n] = j0[v * 4 + k];
                                cage.weights[v * 4 + n] = w0[v * 4 + k];
                                n++;
                            }
                        }
                        if (n == 0 && j1 != null && w1 != null) {
                            for (int k = 0; k < 4 && n < 4; k++) {
                                cage.joints[v * 4 + n] = j1[v * 4 + k];
                                cage.weights[v * 4 + n] = w1[v * 4 + k];
                                n++;
                            }
                        }
                    }
                    int[][] faces = new int[faceSizes.length][];
                    int p = 0;
                    for (int f = 0; f < faceSizes.length; f++) {
                        int n = faceSizes[f];
                        int[] face = new int[n];
                        for (int k = 0; k < n; k++) face[k] = faceIdx[p++];
                        faces[f] = face;
                    }
                    cage.faces = faces;

                    // Official Telegram Catmull-Clark subdivision (OpenSubdiv
                    // equivalent) turns the visible low-poly cage into a smooth duck.
                    for (int l = 0; l < level; l++) {
                        cage = DuckSubdivision.refine(cage);
                    }
                    pos = cage.pos;
                    uv = cage.uv;
                    jointsAttr = cage.joints;
                    weightsAttr = cage.weights;
                    tris = DuckSubdivision.triangulate(cage.faces);
                } else {
                    tris = readInts(prim.getInt("indices"));
                    uv = readFloats(attrs.getInt("TEXCOORD_0"));
                }

                MeshPart part = new MeshPart();
                part.positions = buffer(pos);
                part.normals = buffer(computeNormals(pos, tris));
                part.uvs = buffer(uv);
                part.indices = shortBuffer(tris);
                part.indexCount = tris.length;
                if (jointsAttr != null && weightsAttr != null) {
                    // Top-4 skinning weights were produced by the subdivider.
                    part.joints = buffer(jointsAttr);
                    part.weights = buffer(weightsAttr);
                    part.skinned = true;
                } else if (attrs.has("JOINTS_0")) {
                    float[] j0 = readFloats(attrs.getInt("JOINTS_0"));
                    float[] w0 = readFloats(attrs.getInt("WEIGHTS_0"));
                    int vc = pos.length / 3;
                    float[] jw = new float[vc * 4];
                    float[] ww = new float[vc * 4];
                    for (int v = 0; v < vc; v++) {
                        float sum = 0;
                        for (int k = 0; k < 4; k++) sum += w0[v * 4 + k];
                        if (sum < 1e-6f) { w0[v * 4] = 1f; sum = 1f; }
                        for (int k = 0; k < 4; k++) {
                            jw[v * 4 + k] = j0[v * 4 + k];
                            ww[v * 4 + k] = w0[v * 4 + k] / sum;
                        }
                    }
                    part.joints = buffer(jw);
                    part.weights = buffer(ww);
                    part.skinned = true;
                }
                parts.add(part);
            }

            // node -> mesh part wiring: the rig node's children name the slot ("mesh/body")
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                if (n.mesh < 0 || n.mesh >= meshes.length()) continue;
                org.json.JSONObject prim = meshes.getJSONObject(n.mesh).getJSONArray("primitives").getJSONObject(0);
                n.meshSlot = prim.has("extras") ? prim.getJSONObject("extras").optString("giftSlot", "") : "";
                partNodes.add(new NodeRef(i, n.meshSlot));
            }
            for (int i = 0; i < nodes.size(); i++) {
                Node c = nodes.get(i);
                if (c.mesh < 0 || !c.name.startsWith("mesh/")) continue;
                String slot = c.name.substring("mesh/".length());
                partBySlot.put(slot, parts.get(c.mesh));
            }

            // Bake static node transforms into the unskinned parts; the shader
            // assumes all vertices already live in the skeleton's space.
            for (NodeRef ref : partNodes) {
                Node n = nodes.get(ref.node);
                if (n.parent < 0) continue;
                int mi = -1;
                for (int k = 0; k < parts.size(); k++) {
                    if (parts.get(k) == partBySlot.get(ref.meshKey)) { mi = k; break; }
                }
                if (mi < 0) continue;
                MeshPart part = parts.get(mi);
                if (part.skinned) continue;
                float[] local = new float[16];
                setTRS(n);
                System.arraycopy(n.local, 0, local, 0, 16);
                // apply the parent chain (excluding world translation of the root)
                Node p = nodes.get(n.parent);
                while (p != null) {
                    setTRS(p);
                    float[] m = new float[16];
                    Matrix.multiplyMM(m, 0, p.local, 0, local, 0);
                    System.arraycopy(m, 0, local, 0, 16);
                    p = p.parent < 0 ? null : nodes.get(p.parent);
                }
                part.positions = transform(part.positions, local);
                part.normals = transformDirections(part.normals, local);
            }

            // materials + textures
            byte[] matFile = readAll(ctx.getAssets().open("duck3d/duck.materials.glb"));
            int mjl = readInt(matFile, 12);
            String mjson = new String(matFile, 20, mjl, "UTF-8");
            org.json.JSONObject mroot = new org.json.JSONObject(mjson);
            byte[] matBin = slice(matFile, 20 + mjl + 8, readInt(matFile, 20 + mjl));
            org.json.JSONArray mViews = mroot.getJSONArray("bufferViews");
            org.json.JSONArray images = mroot.optJSONArray("images");
            int[] imageTex = new int[images == null ? 0 : images.length()];
            for (int i = 0; i < imageTex.length; i++) imageTex[i] = 0;
            if (images != null) {
                for (int i = 0; i < images.length(); i++) {
                    org.json.JSONObject img = images.getJSONObject(i);
                    Integer bv = null;
                    if (img.has("extensions") && img.getJSONObject("extensions").has("EXT_binary_image")) {
                        bv = img.getJSONObject("extensions").getJSONObject("EXT_binary_image").getInt("bufferView");
                    } else if (img.has("bufferView")) {
                        bv = img.getInt("bufferView");
                    }
                    if (bv == null) continue;
                    org.json.JSONObject v = mViews.getJSONObject(bv);
                    int off = v.has("byteOffset") ? v.getInt("byteOffset") : 0;
                    byte[] bytes = slice(matBin, off, v.getInt("byteLength"));
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bmp != null) imageTex[i] = texFromBitmap(bmp);
                }
            }
            org.json.JSONArray textures = mroot.optJSONArray("textures");
            org.json.JSONArray mats = mroot.optJSONArray("materials");
            if (mats != null) {
                for (int i = 0; i < mats.length(); i++) {
                    org.json.JSONObject mat = mats.getJSONObject(i);
                    String slot = mat.has("extras") ? mat.getJSONObject("extras").optString("giftSlot", null) : null;
                    if (slot == null) continue;
                    org.json.JSONObject pbr = mat.optJSONObject("pbrMetallicRoughness");
                    MeshPart part = partBySlot.get(slot);
                    if (part == null || pbr == null) continue;
                    if (pbr.has("baseColorFactor")) {
                        org.json.JSONArray f = pbr.getJSONArray("baseColorFactor");
                        part.color = new float[]{(float) f.optDouble(0, 1), (float) f.optDouble(1, 1), (float) f.optDouble(2, 1), (float) f.optDouble(3, 1)};
                    }
                    if (!pbr.has("baseColorTexture") || textures == null) continue;
                    int texIndex = pbr.getJSONObject("baseColorTexture").getInt("index");
                    int imgIndex = textures.getJSONObject(texIndex).getInt("source");
                    if (imgIndex < 0) imgIndex = textures.getJSONObject(texIndex).getInt("bufferView");
                    if (imgIndex >= 0 && imgIndex < imageTex.length) {
                        part.tex = imageTex[imgIndex];
                    }
                }
            }

            // animation
            byte[] animFile = readAll(ctx.getAssets().open("duck3d/duck_wave.animation.glb"));
            int ajl = readInt(animFile, 12);
            String ajson = new String(animFile, 20, ajl, "UTF-8");
            org.json.JSONObject aroot = new org.json.JSONObject(ajson);
            setBin(slice(animFile, 20 + ajl + 8, readInt(animFile, 20 + ajl)), viewArray(aroot.getJSONArray("bufferViews")));
            readAccessors(ajson);
            org.json.JSONArray anims = aroot.optJSONArray("animations");
            if (anims != null && anims.length() > 0) {
                org.json.JSONObject an = anims.getJSONObject(0);
                org.json.JSONArray samplers = an.getJSONArray("samplers");
                org.json.JSONArray channels = an.getJSONArray("channels");
                ArrayList<Channel> chs = new ArrayList<>();
                for (int i = 0; i < channels.length(); i++) {
                    org.json.JSONObject ch = channels.getJSONObject(i);
                    org.json.JSONObject target = ch.getJSONObject("target");
                    String nodeName = null;
                    if (target.has("extensions") && target.getJSONObject("extensions").has("GIFT_animation_binding")) {
                        nodeName = target.getJSONObject("extensions").getJSONObject("GIFT_animation_binding").getString("node");
                    }
                    if (nodeName == null) continue;
                    Integer ni = nodeByName.get(nodeName);
                    if (ni == null) continue;
                    String path = target.optString("path", "translation");
                    if (!"translation".equals(path) && !"rotation".equals(path) && !"scale".equals(path)) continue;
                    org.json.JSONObject sm = samplers.getJSONObject(ch.getInt("sampler"));
                    Channel c = new Channel();
                    c.node = ni;
                    c.path = "translation".equals(path) ? 0 : "rotation".equals(path) ? 1 : 2;
                    int inAcc = sm.getInt("input"), outAcc = sm.getInt("output");
                    c.times = readFloats(inAcc);
                    c.values = readFloats(outAcc);
                    c.components = accessorMeta.get(outAcc)[4];
                    chs.add(c);
                    waveDuration = Math.max(waveDuration, c.times[c.times.length - 1]);
                }
                waveChannels = chs;
            }
        }

        private int[] viewArray(org.json.JSONArray views) throws Exception {
            int[] out = new int[views.length()];
            for (int i = 0; i < out.length; i++) {
                out[i] = views.getJSONObject(i).optInt("byteOffset", 0);
            }
            return out;
        }

        private static float[] computeNormals(float[] pos, int[] idx) {
            float[] out = new float[pos.length];
            for (int i = 0; i + 2 < idx.length; i += 3) {
                int a = idx[i] * 3, b = idx[i + 1] * 3, c = idx[i + 2] * 3;
                float ax = pos[b] - pos[a], ay = pos[b + 1] - pos[a + 1], az = pos[b + 2] - pos[a + 2];
                float bx = pos[c] - pos[a], by = pos[c + 1] - pos[a + 1], bz = pos[c + 2] - pos[a + 2];
                float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
                for (int j = 0; j < 3; j++) {
                    int vi = idx[i + j] * 3;
                    out[vi] += nx; out[vi + 1] += ny; out[vi + 2] += nz;
                }
            }
            for (int v = 0; v < out.length; v += 3) {
                float l = (float) Math.sqrt(out[v] * out[v] + out[v + 1] * out[v + 1] + out[v + 2] * out[v + 2]);
                if (l > 1e-6f) { out[v] /= l; out[v + 1] /= l; out[v + 2] /= l; }
            }
            return out;
        }

        private static FloatBuffer buffer(float[] arr) {
            ByteBuffer bb = ByteBuffer.allocateDirect(arr.length * 4);
            bb.order(ByteOrder.nativeOrder());
            FloatBuffer fb = bb.asFloatBuffer();
            fb.put(arr);
            fb.position(0);
            return fb;
        }

        private static float[] readBuffer(FloatBuffer b) {
            float[] a = new float[b.capacity()];
            b.position(0);
            b.get(a);
            b.position(0);
            return a;
        }

        private static FloatBuffer transform(FloatBuffer src, float[] m) {
            float[] a = readBuffer(src);
            float[] out = new float[a.length];
            for (int i = 0; i < a.length; i += 3) {
                float x = a[i], y = a[i + 1], z = a[i + 2];
                out[i] = m[0] * x + m[4] * y + m[8] * z + m[12];
                out[i + 1] = m[1] * x + m[5] * y + m[9] * z + m[13];
                out[i + 2] = m[2] * x + m[6] * y + m[10] * z + m[14];
            }
            return buffer(out);
        }

        private static FloatBuffer transformDirections(FloatBuffer src, float[] m) {
            float[] a = readBuffer(src);
            float[] out = new float[a.length];
            for (int i = 0; i < a.length; i += 3) {
                float x = a[i], y = a[i + 1], z = a[i + 2];
                out[i] = m[0] * x + m[4] * y + m[8] * z;
                out[i + 1] = m[1] * x + m[5] * y + m[9] * z;
                out[i + 2] = m[2] * x + m[6] * y + m[10] * z;
            }
            return buffer(out);
        }

        private static ShortBuffer shortBuffer(int[] arr) {
            ByteBuffer bb = ByteBuffer.allocateDirect(arr.length * 2);
            bb.order(ByteOrder.nativeOrder());
            ShortBuffer sb = bb.asShortBuffer();
            for (int v : arr) sb.put((short) v);
            sb.position(0);
            return sb;
        }

        private int texFromBitmap(Bitmap bmp) {
            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
            bmp.recycle();
            return t[0];
        }

        private static int compile(int type, String src) {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new RuntimeException(GLES20.glGetShaderInfoLog(s));
            return s;
        }

        @Override
        public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glClearColor(0, 0, 0, 0);
            if (parts.isEmpty()) {
                try {
                    loadModel();
                } catch (Exception e) {
                    android.util.Log.e("Duck3D", "load failed", e);
                }
            }
            int vs = compile(GLES20.GL_VERTEX_SHADER,
                "uniform mat4 uVP;\n" +
                "uniform mat4 uJoint[32];\n" +
                "attribute vec3 aPos;\n" +
                "attribute vec3 aNormal;\n" +
                "attribute vec2 aUV;\n" +
                "attribute vec4 aJoint;\n" +
                "attribute vec4 aWeight;\n" +
                "varying vec3 vNormal;\n" +
                "varying vec2 vUV;\n" +
                "void main(){\n" +
                "  mat4 skin = uJoint[int(aJoint.x + 0.5)]*aWeight.x + uJoint[int(aJoint.y + 0.5)]*aWeight.y + uJoint[int(aJoint.z + 0.5)]*aWeight.z + uJoint[int(aJoint.w + 0.5)]*aWeight.w;\n" +
                "  vec4 wp = skin * vec4(aPos, 1.0);\n" +
                "  vNormal = mat3(skin) * aNormal;\n" +
                "  vUV = aUV;\n" +
                "  gl_Position = uVP * wp;\n" +
                "}\n");
            int fs = compile(GLES20.GL_FRAGMENT_SHADER,
                "precision mediump float;\n" +
                "uniform sampler2D uTex;\n" +
                "uniform vec4 uColor;\n" +
                "uniform float uUseTex;\n" +
                "uniform vec3 uLight;\n" +
                "varying vec3 vNormal;\n" +
                "varying vec2 vUV;\n" +
                "void main(){\n" +
                "  vec4 c = mix(uColor, texture2D(uTex, vUV), uUseTex);\n" +
                "  float d = max(dot(normalize(vNormal), normalize(uLight)), 0.0);\n" +
                "  gl_FragColor = vec4(c.rgb * (0.75 + 0.4 * d), c.a);\n" +
                "}\n");
            program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, vs);
            GLES20.glAttachShader(program, fs);
            GLES20.glLinkProgram(program);
            int[] ok = new int[1];
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
            if (ok[0] == 0) throw new RuntimeException(GLES20.glGetProgramInfoLog(program));
            uVP = GLES20.glGetUniformLocation(program, "uVP");
            uJoint = GLES20.glGetUniformLocation(program, "uJoint");
            uTex = GLES20.glGetUniformLocation(program, "uTex");
            uColor = GLES20.glGetUniformLocation(program, "uColor");
            uUseTex = GLES20.glGetUniformLocation(program, "uUseTex");
            uLight = GLES20.glGetUniformLocation(program, "uLight");
            aPos = GLES20.glGetAttribLocation(program, "aPos");
            aNormal = GLES20.glGetAttribLocation(program, "aNormal");
            aUV = GLES20.glGetAttribLocation(program, "aUV");
            aJoint = GLES20.glGetAttribLocation(program, "aJoint");
            aWeight = GLES20.glGetAttribLocation(program, "aWeight");
        }

        void startWave() {
            waveClock = 0f;
        }

        @Override
        public void onSurfaceChanged(GL10 gl, int width, int height) {
            GLES20.glViewport(0, 0, width, height);
            float ratio = (float) width / height;
            // Official scene uses an orthographic camera (ymag 3), matching the flat gift look.
            Matrix.orthoM(proj, 0, -ratio * 1.5f, ratio * 1.5f, -1.5f, 1.5f, 0.5f, 40f);
        }

        private static void setTRS(Node n) {
            float[] m = n.local;
            Matrix.setIdentityM(m, 0);
            if (n.scale != null) Matrix.scaleM(m, 0, n.scale[0], n.scale[1], n.scale[2]);
            if (n.rotation != null) {
                float x = n.rotation[0], y = n.rotation[1], z = n.rotation[2], w = n.rotation[3];
                float xx = x * x, yy = y * y, zz = z * z, xy = x * y, xz = x * z, yz = y * z, wx = w * x, wy = w * y, wz = w * z;
                float[] r = {1 - 2 * (yy + zz), 2 * (xy + wz), 2 * (xz - wy), 0,
                             2 * (xy - wz), 1 - 2 * (xx + zz), 2 * (yz + wx), 0,
                             2 * (xz + wy), 2 * (yz - wx), 1 - 2 * (xx + yy), 0,
                             0, 0, 0, 1};
                Matrix.multiplyMM(m, 0, m, 0, r, 0);
            }
            if (n.translation != null) {
                m[12] += n.translation[0];
                m[13] += n.translation[1];
                m[14] += n.translation[2];
            }
        }

        private void resetPose() {
            for (Node n : nodes) {
                n.translation = n.baseTranslation;
                n.rotation = n.baseRotation;
                n.scale = n.baseScale;
            }
        }

        private void applyIdle(float t) {
            Integer b2 = nodeByName.get("bone/body2");
            Integer b1 = nodeByName.get("bone/body1");
            Integer head = nodeByName.get("bone/head");
            if (b1 != null) {
                float s = 1 + (float) Math.sin(t * 2.2) * 0.012f;
                nodes.get(b1).scale = new float[]{s, s, s};
            }
            if (b2 != null) {
                nodes.get(b2).rotation = new float[]{0, 0, (float) Math.sin(t * 2.2) * 0.02f, 1};
            }
            if (head != null) {
                float yaw = (float) Math.sin(t * 0.55) * 0.10f;
                float pitch = (float) Math.sin(t * 0.8 + 1.0) * 0.05f;
                float cy = (float) Math.cos(yaw / 2), sy = (float) Math.sin(yaw / 2);
                float cp = (float) Math.cos(pitch / 2), sp = (float) Math.sin(pitch / 2);
                nodes.get(head).rotation = new float[]{cp * sp * cy + sy * sp, cp * sy + sp * cy, -sy * sp + cy * cp, cp * cy - sy * sp};
            }
        }

        private void applyWave(float t) {
            if (waveChannels == null) return;
            for (Channel ch : waveChannels) {
                float[] times = ch.times, values = ch.values;
                int comps = ch.components;
                int last = times.length - 1;
                float a;
                int seg;
                if (t <= times[0]) { seg = 0; a = 0; }
                else if (t >= times[last]) { seg = last - 1; a = 1; }
                else {
                    seg = 0;
                    while (seg + 1 < last && times[seg + 1] <= t) seg++;
                    float t0 = times[seg], t1 = times[seg + 1];
                    a = (t1 - t0) > 1e-6f ? (t - t0) / (t1 - t0) : 0;
                }
                Node n = nodes.get(ch.node);
                float[] dst;
                if (ch.path == 0) { n.translation = new float[3]; dst = n.translation; }
                else if (ch.path == 1) { n.rotation = new float[4]; dst = n.rotation; }
                else { n.scale = new float[3]; dst = n.scale; }
                for (int c = 0; c < comps; c++) {
                    float v0 = values[seg * comps + c], v1 = values[(seg + 1) * comps + c];
                    dst[c] = v0 + (v1 - v0) * a;
                }
            }
        }

        private void updateWorlds() {
            for (Node n : nodes) { setTRS(n); n.worldDone = false; }
            boolean progress = true;
            while (progress) {
                progress = false;
                for (Node n : nodes) {
                    if (n.worldDone) continue;
                    if (n.parent < 0 || nodes.get(n.parent).worldDone) {
                        if (n.parent < 0) System.arraycopy(n.local, 0, n.world, 0, 16);
                        else Matrix.multiplyMM(n.world, 0, nodes.get(n.parent).world, 0, n.local, 0);
                        n.worldDone = true;
                        progress = true;
                    }
                }
            }
        }

        private void computeSkin() {
            for (int j = 0; j < skinJoints.size() && j < 32; j++) {
                float[] world = nodes.get(skinJoints.get(j)).world;
                Matrix.multiplyMM(jointMats, j * 16, world, 0, inverseBind, j * 16);
            }
        }

        @Override
        public void onDrawFrame(GL10 gl) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            if (parts.isEmpty()) return;
            idleClock += 1f / 30f;
            if (waveClock >= 0) {
                waveClock += 1f / 30f;
                if (waveClock > waveDuration + 0.15f) waveClock = -1f;
            }
            resetPose();
            if (waveClock >= 0) applyWave(waveClock);
            else applyIdle(idleClock);
            updateWorlds();
            computeSkin();

            Matrix.setLookAtM(view, 0, -0.13f, 1.69f, 7.36f, 0f, 1.2f, 0f, 0f, 1f, 0f);
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
            GLES20.glUseProgram(program);
            GLES20.glUniformMatrix4fv(uVP, 1, false, vp, 0);
            GLES20.glUniformMatrix4fv(uJoint, 1, false, jointMats, 0);
            GLES20.glUniform3f(uLight, 0.35f, 0.8f, 0.6f);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glUniform1i(uTex, 0);

            for (MeshPart part : parts) {
                if (part.positions == null || part.indexCount == 0) continue;
                GLES20.glUniform4fv(uColor, 1, part.color, 0);
                GLES20.glUniform1f(uUseTex, part.tex == 0 ? 0f : 1f);
                if (part.tex != 0) GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, part.tex);
                GLES20.glEnableVertexAttribArray(aPos);
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, part.positions);
                GLES20.glEnableVertexAttribArray(aNormal);
                GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 0, part.normals);
                GLES20.glEnableVertexAttribArray(aUV);
                GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 0, part.uvs);
                if (part.skinned) {
                    GLES20.glEnableVertexAttribArray(aJoint);
                    GLES20.glVertexAttribPointer(aJoint, 4, GLES20.GL_FLOAT, false, 0, part.joints);
                    GLES20.glEnableVertexAttribArray(aWeight);
                    GLES20.glVertexAttribPointer(aWeight, 4, GLES20.GL_FLOAT, false, 0, part.weights);
                } else {
                    GLES20.glDisableVertexAttribArray(aJoint);
                    GLES20.glVertexAttrib4f(aJoint, 0, 0, 0, 1);
                    GLES20.glDisableVertexAttribArray(aWeight);
                    GLES20.glVertexAttrib4f(aWeight, 1, 0, 0, 0);
                }
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, part.indexCount, GLES20.GL_UNSIGNED_SHORT, part.indices);
                GLES20.glDisableVertexAttribArray(aPos);
                GLES20.glDisableVertexAttribArray(aNormal);
                GLES20.glDisableVertexAttribArray(aUV);
                if (part.skinned) {
                    GLES20.glDisableVertexAttribArray(aJoint);
                    GLES20.glDisableVertexAttribArray(aWeight);
                }
            }
        }
    }
}
