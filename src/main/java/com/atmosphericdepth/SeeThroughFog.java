package com.atmosphericdepth;

import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import net.runelite.api.Constants;
import net.runelite.api.FloatProjection;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.Projection;
import net.runelite.api.Scene;
import net.runelite.api.WorldView;

import static com.atmosphericdepth.Renderer.*;
import static org.lwjgl.opengl.GL33C.*;

/**
 * Fog on portals, glass, ghosts and everything else that is partly see-through.
 * The GPU plugin draws those last and leaves no depth for them, so the shader cannot reach them. Instead they get the
 * flat fog that the GPU plugin already has, with the color and amount that belong to their zone of 8 x 8 tiles.
 */
@RequiredArgsConstructor
final class SeeThroughFog
{
	private static final int TILE = Perspective.LOCAL_TILE_SIZE, ZONE = Constants.CHUNK_SIZE * TILE;
	private static final int ZONES = Constants.EXTENDED_SCENE_SIZE / Constants.CHUNK_SIZE, OFFSET = Surroundings.OFFSET / Constants.CHUNK_SIZE;
	private static final int STEPS = 6;
	/** The same as in fog.frag. */
	private static final float TOP = 9 * TILE, CREST = 3.8f * TILE;
	private static final float[] TO_SUN = {-0.765f, -0.469f, -0.442f};
	/** Makes the flat fog so wide that a zone has the same amount everywhere. */
	private static final int WIDTH = 1000;

	private final Surroundings surroundings;
	/** The same numbers that the shader gets, see the block in fog.frag and the places in Renderer. */
	private final float[] frame;

	/** The moving see-through models per zone: the sums of x, y and z, and how many there are. */
	private final float[][] models = new float[ZONES * ZONES][4];
	private int program, useFog, fogColor, fogDepth, drawDistance, expandedChunks;
	private boolean active;
	private Scene lastScene;
	private int lastZone;

	private final float[] place = new float[Mood.FOG_SIZE];

	void begin()
	{
		active = false;
		synchronized (models)
		{
			for (float[] model : models)
			{
				Arrays.fill(model, 0);
			}
		}
	}

	/** The game may call this from several threads. */
	void addModel(Scene scene, Model model, int x, int y, int z)
	{
		int zx = Math.floorDiv(x, ZONE) + OFFSET, zz = Math.floorDiv(z, ZONE) + OFFSET;
		if (model.getFaceTransparencies() == null && model.getTransparency() == 0
			|| scene.getWorldViewId() != WorldView.TOPLEVEL || zx < 0 || zz < 0 || zx >= ZONES || zz >= ZONES)
		{
			return;
		}
		synchronized (models)
		{
			float[] sum = models[zx * ZONES + zz];
			sum[0] += x;
			sum[1] += y - TILE;
			sum[2] += z;
			sum[3]++;
		}
	}

	/** The solid world is done, so from here on every zone sets its own fog. */
	void start(int gpuProgram)
	{
		if (gpuProgram != program)
		{
			program = gpuProgram;
			useFog = glGetUniformLocation(gpuProgram, "useFog");
			fogColor = glGetUniformLocation(gpuProgram, "fogColor");
			fogDepth = glGetUniformLocation(gpuProgram, "fogDepth");
			drawDistance = glGetUniformLocation(gpuProgram, "drawDistance");
			expandedChunks = glGetUniformLocation(gpuProgram, "expandedMapLoadingChunks");
		}
		// Without these the see-through things simply stay free of fog
		active = useFog >= 0 && fogColor >= 0 && fogDepth >= 0 && drawDistance >= 0 && expandedChunks >= 0;
		lastScene = null;
		if (active)
		{
			glUniform1i(expandedChunks, WIDTH);
			glUniform1i(fogDepth, WIDTH);
		}
	}

	void prepareZone(Projection projection, Scene scene, int zx, int zz)
	{
		int zone = zx * ZONES + zz;
		if (!active || scene == lastScene && zone == lastZone)
		{
			return;
		}
		lastScene = scene;
		lastZone = zone;
		float[] target = locate(projection, scene, zx, zz);
		float[] fog = fogUpTo(target);
		boolean visible = fog[3] > 0.004f;
		glUniform1i(useFog, visible ? 1 : 0);
		if (visible)
		{
			glUniform4f(fogColor, screen(fog[0] / fog[3]), screen(fog[1] / fog[3]), screen(fog[2] / fog[3]), 1);
			// The GPU plugin fades linearly over the last part of its draw distance, and its shader has these same terms.
			// It mixes screen colors instead of light, which needs a little more fog for the same look.
			float away = Math.max(Math.abs(target[0] - frame[AT_CAMERA]), Math.abs(target[2] - frame[AT_CAMERA + 2]));
			glUniform1i(drawDistance, Math.round((1 - (float) Math.pow(fog[3], 0.8)) * WIDTH * TILE + away + 1.5f * TILE));
		}
	}

	/** The middle of the see-through things in a zone. */
	private float[] locate(Projection projection, Scene scene, int zx, int zz)
	{
		if (scene.getWorldViewId() != WorldView.TOPLEVEL)
		{
			// A boat has a small scene of its own that moves through the world
			float x = (zx + 0.5f) * ZONE, y = -TILE, z = (zz + 0.5f) * ZONE;
			if (!(projection instanceof FloatProjection))
			{
				return new float[]{x, y, z};
			}
			float[] m = ((FloatProjection) projection).getProjection();
			return new float[]{
				m[0] * x + m[4] * y + m[8] * z + m[12],
				m[1] * x + m[5] * y + m[9] * z + m[13],
				m[2] * x + m[6] * y + m[10] * z + m[14],
			};
		}
		float[] sum = models[zx * ZONES + zz];
		if (sum[3] > 0)
		{
			return new float[]{sum[0] / sum[3], sum[1] / sum[3], sum[2] / sum[3]};
		}
		float x = (zx - OFFSET + 0.5f) * ZONE, z = (zz - OFFSET + 0.5f) * ZONE;
		surroundings.sample(x, z, place);
		return new float[]{x, place[Mood.GROUND] - TILE, z};
	}

	/** A rougher version of the sum in fog.frag: average banks instead of real ones. Returns the light of the fog and how much it covers. */
	private float[] fogUpTo(float[] target)
	{
		float dx = target[0] - frame[AT_CAMERA], dy = target[1] - frame[AT_CAMERA + 1], dz = target[2] - frame[AT_CAMERA + 2];
		float inside = Math.min(
			Math.min(target[0] - frame[AT_EDGES], frame[AT_EDGES + 2] - target[0]),
			Math.min(target[2] - frame[AT_EDGES + 1], frame[AT_EDGES + 3] - target[2]));
		float solid = smoothstep(0, frame[AT_EDGE_WIDTH], inside);
		float away = (float) Math.hypot(target[0] - frame[AT_PLAYER], target[2] - frame[AT_PLAYER + 1]);
		solid *= 1 - frame[AT_TOP + 3] * smoothstep(frame[AT_REACH], frame[AT_REACH + 1], away);

		float distance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz), through = 1, before = 0;
		float zx = frame[AT_CAMERA] - frame[AT_PLAYER], zy = frame[AT_CAMERA + 1] - frame[AT_CAMERA + 3], zz = frame[AT_CAMERA + 2] - frame[AT_PLAYER + 1];
		float zoom = (float) Math.sqrt(zx * zx + zy * zy + zz * zz);
		// The same color of the air as in fog.frag: that of the sky behind it, a little warmer towards the sun
		float sunward = Math.max(0, (dx * TO_SUN[0] + dy * TO_SUN[1] + dz * TO_SUN[2]) / Math.max(distance, 1));
		float glow = 0.35f * frame[AT_RAYS] * (float) Math.pow(sunward, 6);
		float[] air = new float[3];
		for (int c = 0; c < 3; c++)
		{
			air[c] = frame[AT_SKY + c] + (frame[AT_SUN + c] - frame[AT_SKY + c]) * glow;
		}
		float[] fog = new float[4];
		for (int i = 1; i <= STEPS; i++)
		{
			float rest = 1 - (float) i / STEPS, now = 1 - rest * rest, middle = (before + now) / 2, part = now - before;
			before = now;
			float x = frame[AT_CAMERA] + dx * middle, y = frame[AT_CAMERA + 1] + dy * middle, z = frame[AT_CAMERA + 2] + dz * middle;
			surroundings.sample(x, z, place);
			float above = place[Mood.GROUND] - y, climb = Math.max(Math.abs(dy) * part / 2, 1), height = saturate(above / TOP);
			float mist = frame[AT_MIST] * place[Mood.MIST] * (column((above + climb) / TOP) - column((above - climb) / TOP)) / (2 * climb / TOP);
			// The same layer with the height of a bank, much weaker because banks only cover part of the ground
			mist += 0.14f * frame[AT_BANKS] * place[Mood.BANKS] * (column((above + climb) / CREST) - column((above - climb) / CREST)) / (climb / CREST);
			float haze = frame[AT_HAZE] * place[Mood.HAZE] * (float) Math.exp(-Math.max(above, 0) / 3000)
				* Math.min(Math.max(distance * middle - zoom, 0) / 2560, 1.5f);
			float passed = (float) Math.exp(-distance * part * clearing(x, z) * (mist + haze));
			float far = smoothstep(0, 5120, Math.max(distance * middle - zoom, 0));
			float share = mist / Math.max(mist + haze, 1e-9f), lit = 0.7f + 0.7f * height;
			for (int c = 0; c < 3; c++)
			{
				float haziness = frame[AT_NEAR + c] + (air[c] - frame[AT_NEAR + c]) * far;
				float misty = (place[Mood.COLOR + c] * 0.85f + air[c] * 0.15f) * lit;
				fog[c] += (haziness * (1 - share) + misty * share) * through * (1 - passed);
			}
			through *= passed;
		}
		for (int c = 0; c < 3; c++)
		{
			fog[c] += air[c] * (1 - solid) * through;
		}
		fog[3] = 1 - through * solid;
		return fog;
	}

	private static float column(float height)
	{
		float above = 1 - saturate(height);
		return Math.min(height, 0) + (1 - above * above * above) / 3;
	}

	private float clearing(float x, float z)
	{
		float cx = frame[AT_CAMERA] - frame[AT_PLAYER], cz = frame[AT_CAMERA + 2] - frame[AT_PLAYER + 1], px = x - frame[AT_PLAYER], pz = z - frame[AT_PLAYER + 1];
		float along = saturate((px * cx + pz * cz) / Math.max(cx * cx + cz * cz, 1));
		float sx = px - cx * along, sz = pz - cz * along;
		float away = smoothstep(frame[AT_PLAYER + 2], frame[AT_PLAYER + 2] * 2.4f, (float) Math.sqrt(sx * sx + sz * sz));
		return frame[AT_PLAYER + 3] + (1 - frame[AT_PLAYER + 3]) * away;
	}

	static float smoothstep(float from, float to, float value)
	{
		float t = saturate((value - from) / (to - from));
		return t * t * (3 - 2 * t);
	}

	private static float saturate(float value)
	{
		return Math.max(0, Math.min(1, value));
	}

	private static float screen(float light)
	{
		return (float) Math.pow(Math.min(1, light), 1 / 2.2);
	}
}
