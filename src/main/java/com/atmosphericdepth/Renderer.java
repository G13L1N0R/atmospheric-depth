package com.atmosphericdepth;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Perspective;
import net.runelite.api.Scene;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.util.ImageUtil;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL33C.*;

/**
 * Draws the fog over the solid world, right after the GPU plugin is done with it and before the see-through things
 * and the interface are added. All it needs is the picture and its depth.
 */
final class Renderer
{
	private static final int TILE = Perspective.LOCAL_TILE_SIZE;

	/** Fog per unit of length for a mood with the number 1. */
	private static final float MIST = 2.4e-4f, BANKS = 5.1e-3f, HAZE = 5e-5f;

	/** Texture units and a buffer binding far away from the ones of the GPU plugin. */
	private static final int PICTURE = 20, DEPTHS = 21, PLACES = 22, NOISE = 23, FRAME = 8;

	private final Client client;
	private final AtmosphericDepthConfig config;
	private final Surroundings surroundings;
	/** What the fog looks like in this frame, in the order of the block in fog.frag. */
	private final float[] frame = new float[14 * 4];
	/** Where the numbers are that SeeThroughFog reads too, or that do not fill a whole row. */
	static final int AT_CAMERA = 0, AT_RAYS = 11, AT_PLAYER = 16, AT_EDGES = 20, AT_MIST = 30, AT_HAZE = 31, AT_SKY = 32, AT_EDGE_WIDTH = 35,
		AT_TOP = 36, AT_SUN = 40, AT_BANKS = 43, AT_FAR = 44, AT_NEAR = 48, AT_REACH = 52;
	final SeeThroughFog seeThrough;

	/** The mood to show everywhere, or -1 to follow the map. */
	volatile int fixedMood = -1;

	private boolean started, drawing;
	private volatile boolean sceneChanged = true;
	private int builtFor, frames;
	private long lastTime, builtAt;
	private double wind;
	/** How much of the fog is there, see the setting for PvP and instances. */
	private float share = 1;
	/** West, south, east and north of the part of the world that shows, in units from the origin of the whole world. */
	private final double[] borders = new double[4];

	private int gpuProgram, useFog, program, triangle, uniforms, places, noise;
	private int copy, picture, depths, width, height;
	private int timer;
	private boolean measuring;
	/** The time that the GPU needs for one frame of fog. */
	double millis;

	Renderer(Client client, AtmosphericDepthConfig config, Surroundings surroundings)
	{
		this.client = client;
		this.config = config;
		this.surroundings = surroundings;
		seeThrough = new SeeThroughFog(surroundings, frame);
	}

	void sceneChanged()
	{
		sceneChanged = true;
	}

	void beginWorld(Scene scene, float x, float y, float z, float pitch, float yaw)
	{
		seeThrough.begin();
		drawing = true;
		int current = glGetInteger(GL_CURRENT_PROGRAM);
		if (current != gpuProgram)
		{
			gpuProgram = current;
			useFog = glGetUniformLocation(gpuProgram, "useFog");
		}
		if (!started)
		{
			start();
			started = true;
		}
		// Our fog replaces the flat one of the GPU plugin. That switch is the only thing we change there.
		glUseProgram(gpuProgram);
		glUniform1i(useFog, 0);

		int plane = client.getTopLevelWorldView().getPlane(), wanted = fixedMood * 4 + plane;
		int extra = client.getExpandedMapLoading() * Constants.CHUNK_SIZE;
		long time = System.currentTimeMillis();
		// The weather changes so slowly that a look every 5 seconds does not show
		if (sceneChanged || wanted != builtFor || time - builtAt > 5_000)
		{
			sceneChanged = false;
			builtAt = time;
			surroundings.minutes = time / 60_000.0;
			builtFor = wanted;
			surroundings.build(scene, plane, extra, fixedMood);
			FloatBuffer numbers = BufferUtils.createFloatBuffer(Surroundings.SIZE * Surroundings.SIZE * Mood.FOG_SIZE);
			surroundings.write(numbers);
			glActiveTexture(GL_TEXTURE0 + PLACES);
			glBindTexture(GL_TEXTURE_2D_ARRAY, places);
			glTexImage3D(GL_TEXTURE_2D_ARRAY, 0, GL_RGBA16F, Surroundings.SIZE, Surroundings.SIZE, 2, 0, GL_RGBA, GL_FLOAT, numbers.flip());
			glActiveTexture(GL_TEXTURE0);
		}
		describe(scene, extra, x, y, z, pitch, yaw);
	}

	private void describe(Scene scene, int extra, float x, float y, float z, float pitch, float yaw)
	{
		float px = client.getCameraFocalPointX(), py = client.getCameraFocalPointY(), pz = client.getCameraFocalPointZ();
		float zoom = (float) Math.sqrt((x - px) * (x - px) + (y - py) * (y - py) + (z - pz) * (z - pz));
		float[] air = surroundings.airAround(px, pz);
		long now = System.nanoTime();
		double seconds = Math.min(0.25, (now - lastTime) / 1e9);
		lastTime = now;
		wind += seconds * air[Mood.WIND] * config.wind() / 100;
		// Over a second, so that the fog does not jump at the ditch of the Wilderness
		float wanted = isDangerous(client) ? config.danger() / 100f : 1;
		share += Math.max(-seconds, Math.min(seconds, wanted - share));
		float density = share * config.density() / 100, mist = density * MIST * config.groundMist() / 100;

		// The same rotations as in the GPU plugin
		float sp = (float) Math.sin(pitch), cp = (float) Math.cos(pitch), sy = (float) Math.sin(yaw), cy = (float) Math.cos(yaw);
		float w = 0.5f * client.getViewportWidth() / client.getScale(), h = 0.5f * client.getViewportHeight() / client.getScale();

		float range = scene.getDrawDistance() * TILE;
		double baseX = scene.getBaseX() * TILE, baseZ = scene.getBaseY() * TILE;
		double low = (1 - extra) * TILE, high = (103 + extra) * TILE;
		double[] loaded = {baseX + low, baseZ + low, baseX + high, baseZ + high};
		for (int i = 0; i < 4; i++)
		{
			// New land appears out of the haze at 20 tiles per second. After a teleport there is nothing to hide.
			int outwards = i < 2 ? -1 : 1;
			double missing = (loaded[i] - borders[i]) * outwards;
			borders[i] = missing < 0 || missing > 64 * TILE ? loaded[i] : borders[i] + outwards * Math.min(missing, seconds * 20 * TILE);
		}

		row(0, x, y, z, py);
		row(1, -cp * sy, sp, cp * cy, GL.getCapabilities().OpenGL45 ? 1 : 0);
		// There is no sun underground
		row(2, cy * w, 0, sy * w, config.godRays() / 100f * (1 - air[Mood.CAVE]));
		row(3, -sp * sy * h, -cp * h, sp * cy * h, scene.getSkybox() == null ? 0 : 1);
		// The clear area grows when the camera moves away, so it always covers the same part of the screen
		float left = 1 - config.clearCenter() / 100f;
		row(4, px, pz, Math.max(6 * TILE, 0.42f * zoom) * config.clearSize() / 100, left * left * left);
		row(5, Math.max((float) (borders[0] - baseX), x - range), Math.max((float) (borders[1] - baseZ), z - range),
			Math.min((float) (borders[2] - baseX), x + range), Math.min((float) (borders[3] - baseZ), z + range));
		// The patterns lie still in the world and not in the loaded part of it, apart from the wind
		row(6, repeat(baseX - wind, 8192), repeat(baseZ - 0.4 * wind, 8192), repeat(baseX - 1.4 * wind, 4096), repeat(baseZ - 0.6 * wind, 4096));
		row(7, repeat((12 * baseX + 5 * baseZ) / 13 - 2 * wind, 12288), repeat((12 * baseZ - 5 * baseX) / 13, 4096),
			mist, density * HAZE);
		System.arraycopy(air, 0, frame, AT_SKY, Mood.AIR_SIZE);
		// In a tunnel light reaches as far as the game shows monsters, in an open cave three times further
		float open = Math.max(0, Math.min(1, (air[Mood.OPEN] - 0.45f) / 0.25f));
		frame[AT_REACH] = (15 + 30 * open) * TILE;
		frame[AT_REACH + 1] = (36 + 54 * open) * TILE;
		frame[AT_EDGE_WIDTH] = Math.min(14 * TILE, 0.35f * range);
		frame[AT_BANKS] = surroundings.banks ? density * BANKS * config.groundMist() / 100 : 0;
		frame[AT_FAR + 3] = mist * air[Mood.FAR + 3];
	}

	// shortcut: a player-owned house is an instance too, and bosses outside an instance do not count.
	// Needs a list of regions if players ask.
	static boolean isDangerous(Client client)
	{
		return client.getTopLevelWorldView().isInstance()
			|| client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) == 1
			|| client.getVarbitValue(VarbitID.PVP_AREA_CLIENT) == 1;
	}

	private void row(int row, float x, float y, float z, float w)
	{
		frame[row * 4] = x;
		frame[row * 4 + 1] = y;
		frame[row * 4 + 2] = z;
		frame[row * 4 + 3] = w;
	}

	private static float repeat(double value, int size)
	{
		return (float) (value / size % 1);
	}

	void drawFog()
	{
		if (!drawing)
		{
			return;
		}
		drawing = false;
		int target = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
		int[] view = new int[4];
		glGetIntegerv(GL_VIEWPORT, view);
		if (!measuring)
		{
			glBeginQuery(GL_TIME_ELAPSED, timer);
		}
		try
		{
			if (view[2] != width || view[3] != height)
			{
				resize(view[2], view[3]);
			}
			// A shader cannot read what it is drawing on, so it gets a copy
			glBindFramebuffer(GL_READ_FRAMEBUFFER, target);
			glBindFramebuffer(GL_DRAW_FRAMEBUFFER, copy);
			glBlitFramebuffer(view[0], view[1], view[0] + width, view[1] + height, 0, 0, width, height,
				GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT, GL_NEAREST);
			glBindFramebuffer(GL_FRAMEBUFFER, target);

			bind(PICTURE, GL_TEXTURE_2D, picture);
			bind(DEPTHS, GL_TEXTURE_2D, depths);
			bind(PLACES, GL_TEXTURE_2D_ARRAY, places);
			bind(NOISE, GL_TEXTURE_2D, noise);
			glBindBufferBase(GL_UNIFORM_BUFFER, FRAME, uniforms);
			glBufferSubData(GL_UNIFORM_BUFFER, 0, frame);
			glUseProgram(program);
			glBindVertexArray(triangle);
			glDisable(GL_BLEND);
			glDisable(GL_CULL_FACE);
			glDisable(GL_DEPTH_TEST);
			glDepthMask(false);
			glDrawArrays(GL_TRIANGLES, 0, 3);
		}
		finally
		{
			// Hand everything back the way it was, also after an error halfway
			readTimer();
			glBindFramebuffer(GL_FRAMEBUFFER, target);
			glActiveTexture(GL_TEXTURE0);
			glBindVertexArray(0);
			glBindBuffer(GL_UNIFORM_BUFFER, 0);
			glUseProgram(gpuProgram);
			glEnable(GL_BLEND);
			glEnable(GL_CULL_FACE);
			glEnable(GL_DEPTH_TEST);
			glDepthMask(true);
		}
		seeThrough.start(gpuProgram);
		int error = frames++ < 100 ? glGetError() : GL_NO_ERROR;
		if (error != GL_NO_ERROR)
		{
			throw new IllegalStateException("OpenGL error 0x" + Integer.toHexString(error));
		}
	}

	private void start()
	{
		while (glGetError() != GL_NO_ERROR)
		{
			// Errors from before this point are not ours
		}
		program = glCreateProgram();
		int vertex = compile(GL_VERTEX_SHADER, "fog.vert"), fragment = compile(GL_FRAGMENT_SHADER, "fog.frag");
		glAttachShader(program, vertex);
		glAttachShader(program, fragment);
		glLinkProgram(program);
		glDeleteShader(vertex);
		glDeleteShader(fragment);
		if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE)
		{
			throw new IllegalStateException(glGetProgramInfoLog(program));
		}
		glUseProgram(program);
		glUniform1i(glGetUniformLocation(program, "picture"), PICTURE);
		glUniform1i(glGetUniformLocation(program, "depths"), DEPTHS);
		glUniform1i(glGetUniformLocation(program, "places"), PLACES);
		glUniform1i(glGetUniformLocation(program, "noise"), NOISE);
		glUniformBlockBinding(program, glGetUniformBlockIndex(program, "Frame"), FRAME);

		triangle = glGenVertexArrays();
		uniforms = glGenBuffers();
		glBindBuffer(GL_UNIFORM_BUFFER, uniforms);
		glBufferData(GL_UNIFORM_BUFFER, frame, GL_DYNAMIC_DRAW);

		places = texture(PLACES, GL_TEXTURE_2D_ARRAY, GL_LINEAR, GL_CLAMP_TO_EDGE);
		noise = texture(NOISE, GL_TEXTURE_2D, GL_LINEAR, GL_REPEAT);
		BufferedImage image = ImageUtil.loadImageResource(Renderer.class, "noise.png");
		ByteBuffer pixels = BufferUtils.createByteBuffer(image.getWidth() * image.getHeight() * 4);
		pixels.asIntBuffer().put(image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()));
		glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, image.getWidth(), image.getHeight(), 0, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
		glGenerateMipmap(GL_TEXTURE_2D);

		picture = texture(PICTURE, GL_TEXTURE_2D, GL_NEAREST, GL_CLAMP_TO_EDGE);
		depths = texture(DEPTHS, GL_TEXTURE_2D, GL_NEAREST, GL_CLAMP_TO_EDGE);
		copy = glGenFramebuffers();
		timer = glGenQueries();
		glActiveTexture(GL_TEXTURE0);
	}

	private void resize(int newWidth, int newHeight)
	{
		width = newWidth;
		height = newHeight;
		bind(PICTURE, GL_TEXTURE_2D, picture);
		glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0);
		bind(DEPTHS, GL_TEXTURE_2D, depths);
		glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT32F, width, height, 0, GL_DEPTH_COMPONENT, GL_FLOAT, 0);
		glBindFramebuffer(GL_FRAMEBUFFER, copy);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, picture, 0);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depths, 0);
	}

	private static int compile(int type, String file)
	{
		int shader = glCreateShader(type);
		try (InputStream in = Renderer.class.getResourceAsStream(file))
		{
			glShaderSource(shader, new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
		catch (IOException ex)
		{
			throw new IllegalStateException(ex);
		}
		glCompileShader(shader);
		if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE)
		{
			throw new IllegalStateException(file + ": " + glGetShaderInfoLog(shader));
		}
		return shader;
	}

	private static int texture(int unit, int kind, int filter, int wrap)
	{
		int texture = glGenTextures();
		bind(unit, kind, texture);
		glTexParameteri(kind, GL_TEXTURE_MIN_FILTER, filter);
		glTexParameteri(kind, GL_TEXTURE_MAG_FILTER, filter);
		glTexParameteri(kind, GL_TEXTURE_WRAP_S, wrap);
		glTexParameteri(kind, GL_TEXTURE_WRAP_T, wrap);
		return texture;
	}

	private static void bind(int unit, int kind, int texture)
	{
		glActiveTexture(GL_TEXTURE0 + unit);
		glBindTexture(kind, texture);
	}

	/** Keeps the time that the GPU needs, smoothed. The next measurement starts when this one has arrived. */
	private void readTimer()
	{
		if (!measuring)
		{
			glEndQuery(GL_TIME_ELAPSED);
			measuring = true;
		}
		else if (glGetQueryObjecti(timer, GL_QUERY_RESULT_AVAILABLE) == GL_TRUE)
		{
			millis += (glGetQueryObjectui64(timer, GL_QUERY_RESULT) / 1e6 - millis) * (millis == 0 ? 1 : 0.05);
			measuring = false;
		}
	}

	void destroy()
	{
		if (started)
		{
			glDeleteProgram(program);
			glDeleteVertexArrays(triangle);
			glDeleteBuffers(uniforms);
			glDeleteTextures(new int[]{places, noise, picture, depths});
			glDeleteFramebuffers(copy);
			glDeleteQueries(timer);
		}
	}
}
