package com.atmosphericdepth;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.Constants;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;

/**
 * The fog on every spot of the loaded part of the world, in cells of 2 x 2 tiles.
 * The region map gives the mood of the land. Water, lava and roofs come from the ground itself.
 */
final class Surroundings
{
	private static final int CELL = 2;
	static final int SIZE = Constants.EXTENDED_SCENE_SIZE / CELL;
	/** The loaded world starts this many tiles before tile 0. */
	static final int OFFSET = (Constants.EXTENDED_SCENE_SIZE - Constants.SCENE_SIZE) / 2;
	private static final float UNITS = 128f * CELL;
	/** The color of a tile that the game does not draw. */
	private static final int HIDDEN = 12345678;
	/** The sky follows everything within this many cells of the player. */
	private static final int REACH = 10;

	private final List<Mood> moods;
	private final RegionMap map;
	private final int[] textureMoods = new int[256], overlayMoods = new int[256];
	private final int water, lava;

	private final int[] cells = new int[SIZE * SIZE];
	private final float[][] fog = new float[Mood.FOG_SIZE][SIZE * SIZE];
	private final float[] temp = new float[SIZE * SIZE];
	/** How much of its mist every place has right now, from 0 to 1. */
	private final float[] amount = new float[SIZE * SIZE];
	/** 1 where a place has a floor, 0 in the emptiness around a cave. */
	private final float[] floors = new float[SIZE * SIZE];
	/** 0 where the emptiness around a cave is black. */
	private final int[] sky = new int[SIZE * SIZE];
	/** Whether there are banks anywhere, or the shader would look for them in vain. */
	boolean banks;
	double minutes;

	Surroundings(List<Mood> moods, RegionMap map)
	{
		this.moods = moods;
		this.map = map;
		water = Mood.indexOf(moods, "water");
		lava = Mood.indexOf(moods, "lava");
		Arrays.fill(textureMoods, -1);
		Arrays.fill(overlayMoods, -1);
		for (int i = 0; i < moods.size(); i++)
		{
			for (int texture : moods.get(i).textures)
			{
				textureMoods[texture] = i;
			}
			for (int overlay : moods.get(i).overlays)
			{
				overlayMoods[overlay] = i;
			}
		}
	}

	/**
	 * @param extra how many tiles are loaded around the normal 104 x 104
	 * @param fixed a mood to use for all land, or -1 to follow the map
	 */
	void build(Scene scene, int plane, int extra, int fixed)
	{
		int[] count = new int[moods.size()];
		float[] roofs = new float[SIZE * SIZE];
		int common = 0, known = 0, dark = 0;
		for (int cell = 0; cell < cells.length; cell++)
		{
			int[] at = worldPoint(scene, cell % SIZE * CELL, cell / SIZE * CELL, plane);
			int mood = fixed >= 0 ? fixed : at == null ? -1 : map.moodAt(at[0], at[1]);
			sky[cell] = fixed < 0 && at != null && map.isDark(at[0], at[1]) ? 0 : 1;
			known += at == null ? 0 : 1;
			dark += 1 - sky[cell];
			cells[cell] = mood;
			common = mood >= 0 && ++count[mood] > count[common] ? mood : common;
		}
		for (int cell = 0; cell < cells.length; cell++)
		{
			// The empty space around an instance looks like the rest of it
			sky[cell] = cells[cell] < 0 && 2 * dark > known ? 0 : sky[cell];
			cells[cell] = cells[cell] < 0 ? common : cells[cell];
			setFog(cell, moods.get(cells[cell]));
		}
		// Areas run into each other over about 24 tiles
		blur(3);
		blur(3);

		for (int cell = 0; cell < cells.length; cell++)
		{
			// Beyond the loaded tiles, go on with the last one. Then nothing changes there when the map loads further.
			int x = loaded(cell % SIZE * CELL, extra), z = loaded(cell / SIZE * CELL, extra);
			Mood land = moods.get(cells[cell]);
			// Outside, fog lies on the ground even if the player is upstairs. In a cave every floor has its own.
			int floor = land.cave ? plane : 0;
			Tile tile = scene.getExtendedTiles()[floor][x][z];
			fog[Mood.GROUND][cell] = scene.getTileHeights()[floor][x][z];

			int wet = tile == null ? -1 : wetMood(tile, scene.getOverlayIds()[floor][x][z]);
			if (wet == water || wet >= 0 && wet != lava && land.ownWater)
			{
				fog[Mood.MIST][cell] *= 1.4f;
			}
			else if (wet >= 0)
			{
				setFog(cell, moods.get(wet));
				cells[cell] = wet == lava ? cells[cell] : wet;
			}
			floors[cell] = hasFloor(tile) ? 1 : 0;
			if (land.cave && floors[cell] == 0)
			{
				// A cave ends where its floor ends, so the mist thins out towards the emptiness around it
				fog[Mood.MIST][cell] = 0;
				fog[Mood.BANKS][cell] = 0;
				fog[Mood.HAZE][cell] = 0;
			}
			roofs[cell] = (scene.getExtendedTileSettings()[0][x][z] & Constants.TILE_FLAG_UNDER_ROOF) != 0 ? 1 : 0;
			if (!land.cave && roofs[cell] > 0)
			{
				fog[Mood.MIST][cell] = 0;
				fog[Mood.BANKS][cell] = 0;
				fog[Mood.HAZE][cell] *= 0.3f;
			}
		}
		Arrays.fill(amount, 1);
		if (fixed < 0)
		{
			weather(scene.getBaseX() - OFFSET, scene.getBaseY() - OFFSET, roofs);
		}
		// Shores and walls stay much sharper
		blur(1);
		banks = false;
		for (float here : fog[Mood.BANKS])
		{
			// The shader ignores less than this
			banks |= here > 0.01f;
		}
	}

	/**
	 * Haze gives depth and is always there, but mist comes and goes. It gathers in low ground first, and hardly gets in
	 * between buildings, so streets and courtyards stay clear.
	 */
	private void weather(int west, int south, float[] roofs)
	{
		float[] ground = fog[Mood.GROUND].clone();
		spread(ground, 8);
		spread(roofs, 6);
		for (int cell = 0; cell < cells.length; cell++)
		{
			Mood mood = moods.get(cells[cell]);
			if (!mood.cave)
			{
				// Heights count down, so what is lower than the land around it has a larger number
				float hollow = Math.max(-1, Math.min(1, (fog[Mood.GROUND][cell] - ground[cell]) / 256));
				float now = misty(west + cell % SIZE * CELL, south + cell / SIZE * CELL, minutes, hollow);
				float built = Math.min(1, 4 * roofs[cell]);
				amount[cell] = (mood.steady + (1 - mood.steady) * now) * (1 - built * (0.9f - 0.4f * mood.steady));
			}
		}
		spread(amount, 2);
		for (int cell = 0; cell < cells.length; cell++)
		{
			fog[Mood.MIST][cell] *= amount[cell];
			fog[Mood.BANKS][cell] *= amount[cell];
		}
	}

	/** Whether it is misty at a spot in the world, from 0 to 1. Patches are about 100 tiles wide and last about 20 minutes. */
	static float misty(double worldX, double worldY, double minutes, float hollow)
	{
		double x = worldX / 70, y = worldY / 70, t = minutes / 15, sum = 0;
		long x0 = (long) Math.floor(x), y0 = (long) Math.floor(y), t0 = (long) Math.floor(t);
		for (int corner = 0; corner < 8; corner++)
		{
			int i = corner & 1, j = corner >> 1 & 1, k = corner >> 2;
			long seed = (x0 + i) * 73856093L ^ (y0 + j) * 19349663L ^ (t0 + k) * 83492791L;
			seed = (seed ^ seed >>> 33) * 0xff51afd7ed558ccdL;
			double random = ((seed ^ seed >>> 33) >>> 11) / (double) (1L << 53);
			sum += random * near(x - x0, i) * near(y - y0, j) * near(t - t0, k);
		}
		return SeeThroughFog.smoothstep(0.56f, 0.83f, (float) sum + 0.15f * hollow);
	}

	private static double near(double part, int side)
	{
		double eased = SeeThroughFog.smoothstep(0, 1, (float) part);
		return side == 1 ? eased : 1 - eased;
	}

	private void setFog(int cell, Mood mood)
	{
		for (int c = 0; c < Mood.FOG_SIZE; c++)
		{
			fog[c][cell] = c == Mood.GROUND ? fog[c][cell] : mood.fog[c];
		}
	}

	/** Where in the world a spot of the scene is, or null where an instance has nothing. */
	private int[] worldPoint(Scene scene, int x, int z, int plane)
	{
		if (!scene.isInstance())
		{
			return new int[]{scene.getBaseX() + x - OFFSET, scene.getBaseY() + z - OFFSET};
		}
		// An instance is a patchwork of pieces of 8 x 8 tiles from elsewhere in the world
		int chunkX = clamp((x - OFFSET) / 8, 12), chunkZ = clamp((z - OFFSET) / 8, 12);
		int chunk = scene.getInstanceTemplateChunks()[plane][chunkX][chunkZ];
		return chunk == -1 ? null : new int[]{(chunk >> 14 & 0x3FF) * 8, (chunk >> 3 & 0x7FF) * 8};
	}

	/** Whether there is a floor to see. The game also paints emptiness pitch black, without a texture. */
	private static boolean hasFloor(Tile tile)
	{
		if (tile == null)
		{
			return false;
		}
		SceneTilePaint paint = tile.getSceneTilePaint();
		// The lowest 7 bits of a color are how light it is
		return tile.getSceneTileModel() != null || tile.getBridge() != null
			|| paint != null && paint.getNeColor() != HIDDEN && (paint.getTexture() != -1 || (paint.getNeColor() & 0x7F) > 2);
	}

	/** The mood of the water or lava on a tile, or -1. */
	private int wetMood(Tile tile, int overlay)
	{
		int mood = overlay < 256 ? overlayMoods[overlay & 0xFF] : -1;
		SceneTileModel model = tile.getSceneTileModel();
		if (tile.getSceneTilePaint() != null)
		{
			mood = Math.max(mood, textureMood(tile.getSceneTilePaint().getTexture()));
		}
		else if (model != null && model.getTriangleTextureId() != null)
		{
			for (int texture : model.getTriangleTextureId())
			{
				mood = Math.max(mood, textureMood(texture));
			}
		}
		// Under a bridge lies another tile
		return mood < 0 && tile.getBridge() != null ? wetMood(tile.getBridge(), 0) : mood;
	}

	private int textureMood(int texture)
	{
		return texture >= 0 && texture < 256 ? textureMoods[texture] : -1;
	}

	private static int loaded(int tile, int extra)
	{
		return Math.max(OFFSET - extra + 1, Math.min(OFFSET + extra + Constants.SCENE_SIZE - 2, tile));
	}

	private static int clamp(int value, int max)
	{
		return Math.max(0, Math.min(max, value));
	}

	/** Averages every cell with its neighbors. Each pass blurs the rows and swaps the axes, so two passes do both. */
	private void blur(int radius)
	{
		for (float[] channel : fog)
		{
			spread(channel, radius);
		}
	}

	private void spread(float[] channel, int radius)
	{
		blurRows(channel, temp, radius);
		blurRows(temp, channel, radius);
	}

	private static void blurRows(float[] in, float[] out, int radius)
	{
		for (int row = 0; row < SIZE; row++)
		{
			int start = row * SIZE;
			double sum = 0;
			for (int j = -radius; j <= radius; j++)
			{
				sum += in[start + clamp(j, SIZE - 1)];
			}
			for (int i = 0; i < SIZE; i++)
			{
				out[i * SIZE + row] = (float) (sum / (2 * radius + 1));
				// The next cell has one new neighbor and loses one
				sum += in[start + clamp(i + radius + 1, SIZE - 1)] - in[start + clamp(i - radius, SIZE - 1)];
			}
		}
	}

	float[] airAround(float localX, float localZ)
	{
		float[] air = new float[Mood.AIR_SIZE];
		float x = cellAt(localX), z = cellAt(localZ), total = 0, ring = 0, floor = 0;
		for (int cz = (int) z - REACH; cz <= z + REACH + 1; cz++)
		{
			for (int cx = (int) x - REACH; cx <= x + REACH + 1; cx++)
			{
				float weight = Math.max(0, 1 - ((cx - x) * (cx - x) + (cz - z) * (cz - z)) / (REACH * REACH));
				int cell = clamp(cz, SIZE - 1) * SIZE + clamp(cx, SIZE - 1);
				Mood mood = moods.get(cells[cell]);
				for (int c = 0; c < air.length; c++)
				{
					// The mist in front of the sky comes and goes with that on the ground, and the sky itself can be black
					boolean light = c % 4 != 3 && (c < Mood.FAR || c >= Mood.NEAR);
					air[c] += mood.air[c] * weight * (c == Mood.FAR + 3 ? amount[cell] : light ? sky[cell] : 1);
				}
				// Around 17 tiles away counts most, because every room has a floor close by
				float share = weight * (1 - weight) * (1 - weight) * (1 - weight);
				ring += share;
				floor += share * floors[cell];
				total += weight;
			}
		}
		for (int c = 0; c < air.length; c++)
		{
			air[c] /= total;
		}
		air[Mood.OPEN] = floor / ring;
		return air;
	}

	Mood moodAt(float localX, float localZ)
	{
		return moods.get(cells[clamp(Math.round(cellAt(localZ)), SIZE - 1) * SIZE + clamp(Math.round(cellAt(localX)), SIZE - 1)]);
	}

	/** The same as a linear texture lookup in the shader. */
	void sample(float localX, float localZ, float[] out)
	{
		float x = Math.max(0, Math.min(SIZE - 1.001f, cellAt(localX))), z = Math.max(0, Math.min(SIZE - 1.001f, cellAt(localZ)));
		int cell = (int) z * SIZE + (int) x;
		x -= (int) x;
		z -= (int) z;
		for (int c = 0; c < out.length; c++)
		{
			float[] f = fog[c];
			out[c] = (f[cell] * (1 - x) + f[cell + 1] * x) * (1 - z) + (f[cell + SIZE] * (1 - x) + f[cell + SIZE + 1] * x) * z;
		}
	}

	private static float cellAt(float local)
	{
		return local / UNITS + (float) OFFSET / CELL - 0.5f;
	}

	/** Two layers with four numbers per cell. */
	void write(FloatBuffer out)
	{
		for (int first = 0; first < Mood.FOG_SIZE; first += 4)
		{
			for (int cell = 0; cell < cells.length; cell++)
			{
				for (int c = first; c < first + 4; c++)
				{
					out.put(fog[c][cell]);
				}
			}
		}
	}
}
