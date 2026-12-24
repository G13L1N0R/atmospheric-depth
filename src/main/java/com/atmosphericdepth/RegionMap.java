package com.atmosphericdepth;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.client.util.ImageUtil;

/** Which mood belongs to which place in the world, painted in two pictures with one color per mood. */
final class RegionMap
{
	private static final int SURFACE_X = 960, SURFACE_Y = 2048, SURFACE_TOP = 4224, SURFACE_SCALE = 4;
	private static final int BELOW_Y = 1216, BELOW_SCALE = 8;

	/** shortcut: a byte holds 127 moods, use a short when there are more */
	private final byte[][] surface, below;
	/** Underground places where the emptiness around a cave is black, the same as with RuneLite's Skybox plugin. */
	private final BufferedImage dark;
	private final int open, cave;

	RegionMap(List<Mood> moods)
	{
		surface = load("surface.png", moods);
		below = load("underground.png", moods);
		dark = ImageUtil.loadImageResource(RegionMap.class, "dark.png");
		open = Mood.indexOf(moods, "meadow");
		cave = Mood.indexOf(moods, "cave");
	}

	int moodAt(int worldX, int worldY)
	{
		// Caves and instances lie on the same coordinates, north of the surface
		return worldY >= SURFACE_Y && worldY < SURFACE_TOP
			? pick(surface, (worldX - SURFACE_X) / SURFACE_SCALE, (worldY - SURFACE_Y) / SURFACE_SCALE, open)
			: pick(below, worldX / BELOW_SCALE, (worldY - BELOW_Y) / BELOW_SCALE, cave);
	}

	boolean isDark(int worldX, int worldY)
	{
		int column = worldX / BELOW_SCALE, row = (worldY - BELOW_Y) / BELOW_SCALE;
		return (worldY < SURFACE_Y || worldY >= SURFACE_TOP)
			&& (column < 0 || column >= dark.getWidth() || row < 0 || row >= dark.getHeight() || (dark.getRGB(column, dark.getHeight() - 1 - row) & 0xFF) == 0);
	}

	private static int pick(byte[][] map, int column, int row, int outside)
	{
		return column < 0 || column >= map.length || row < 0 || row >= map[0].length ? outside : map[column][row];
	}

	private static byte[][] load(String file, List<Mood> moods)
	{
		BufferedImage image = ImageUtil.loadImageResource(RegionMap.class, file);
		Map<Integer, Byte> byColor = new HashMap<>();
		for (int i = 0; i < moods.size(); i++)
		{
			byColor.put(moods.get(i).map, (byte) i);
		}
		byte[][] map = new byte[image.getWidth()][image.getHeight()];
		for (int x = 0; x < map.length; x++)
		{
			for (int y = 0; y < map[x].length; y++)
			{
				map[x][y] = byColor.getOrDefault(image.getRGB(x, map[x].length - 1 - y) & 0xFFFFFF, (byte) 0);
			}
		}
		return map;
	}
}
