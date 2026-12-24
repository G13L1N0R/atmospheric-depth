package com.atmosphericdepth;

import com.google.gson.Gson;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.Constants;
import net.runelite.api.Scene;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.client.util.ImageUtil;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RegionTest
{
	private static final int SIZE = Constants.EXTENDED_SCENE_SIZE;
	/** The middle of the loaded world. */
	private static final float MIDDLE = 52 * 128;

	private final List<Mood> moods = Mood.loadAll(new Gson());
	private final RegionMap map = new RegionMap(moods);

	@Test
	public void theMapsOnlyUseColorsOfMoods()
	{
		for (String file : new String[]{"surface.png", "underground.png"})
		{
			var image = ImageUtil.loadImageResource(RegionMap.class, file);
			for (int x = 0; x < image.getWidth(); x++)
			{
				for (int y = 0; y < image.getHeight(); y++)
				{
					int color = image.getRGB(x, y) & 0xFFFFFF;
					assertTrue(file + " " + x + "," + y, moods.stream().anyMatch(m -> m.map == color));
				}
			}
		}
	}

	/** Coordinates of teleports, fairy rings and dungeons from RuneLite's own world map. */
	@Test
	public void knownPlacesHaveAFittingMood()
	{
		Object[][] places = {
			{"meadow", 3222, 3218}, {"village", 3093, 3248}, {"village", 2895, 3440}, {"harbor", 3028, 3236}, {"harbor", 2808, 3435}, {"harbor", 1802, 3740}, {"city", 3213, 3424}, {"city", 2965, 3381}, {"city", 2757, 3477},
			{"city", 2664, 3306}, {"city", 1643, 3672}, {"city", 3164, 3478}, {"city", 2584, 3097}, {"woods", 2465, 3495}, {"woods", 1662, 3505},
			{"swamp", 3195, 3168}, {"mire", 3468, 3433}, {"toxic", 2199, 3056},
			{"haunted", 3494, 3473}, {"haunted", 3660, 3522}, {"haunted", 3565, 3315}, {"haunted", 3108, 3352},
			{"karamja", 2918, 3176}, {"karamja", 2796, 2791}, {"karamjavolcano", 2845, 3165}, {"jungle", 3050, 2990},
			{"alkharid", 3293, 3163}, {"desert", 3315, 3235}, {"desert", 3406, 3157}, {"fortis", 1681, 3133}, {"savanna", 1425, 2995}, {"amber", 1364, 3277},
			{"snow", 2846, 3940}, {"snow", 2336, 3801}, {"snow", 1624, 3938}, {"north", 2664, 3643}, {"trollheim", 2891, 3678}, {"trollheim", 2670, 3680},
			{"wilderness", 3288, 3888}, {"wilderness", 3234, 3637}, {"arcane", 1632, 3838}, {"volcano", 1504, 3819},
			{"plague", 2500, 3291}, {"elven", 2330, 3172}, {"prifddinas", 3264, 6065},
			{"lavacave", 2480, 5175}, {"crypt", 3187, 4601}, {"glimmer", 3245, 9500}, {"cave", 3049, 9762},
			{"dank", 3174, 9898}, {"icecave", 2952, 9574}, {"meadow", 5000, 3000}, {"cave", 5000, 9000},
		};
		for (Object[] place : places)
		{
			int mood = map.moodAt((int) place[1], (int) place[2]);
			assertEquals(place[1] + "," + place[2], place[0], moods.get(mood).name);
		}
	}

	@Test
	public void theGroundDecidesAboutWater()
	{
		assertEquals("sea", moodWith(3222, 3240, 130));      // ocean next to Lumbridge
		assertEquals("swamp", moodWith(3222, 3240, 25));
		assertEquals("storm", moodWith(3222, 3240, 135));
		assertEquals("meadow", moodWith(3222, 3240, 1));          // a river or a moat belongs to the land around it
		assertEquals("haunted", moodWith(3560, 3480, 1));    // no bright water in Morytania
		assertEquals("snow", moodWith(2850, 3850, 1));
		assertEquals("lavacave", moodWith(2480, 5150, 31));  // lava only glows where it lies
		assertEquals("cave", moodWith(3049, 9762, 25));
	}

	private String moodWith(int x, int y, int texture)
	{
		return around(scene(x - 52, y - 52, texture, null)).moodAt(MIDDLE, MIDDLE).name;
	}

	private Surroundings around(Scene scene)
	{
		Surroundings surroundings = new Surroundings(moods, map);
		surroundings.build(scene, 0, 0, -1);
		return surroundings;
	}

	@Test
	public void instancesUseTheRegionTheyWereCopiedFrom()
	{
		int[][][] chunks = new int[4][13][13];
		for (int[][] plane : chunks)
		{
			for (int[] column : plane)
			{
				Arrays.fill(column, -1);
			}
		}
		// A few pieces of TzHaar in the middle, nothing around it
		for (int x = 5; x < 8; x++)
		{
			for (int z = 5; z < 8; z++)
			{
				chunks[0][x][z] = (2480 / 8 + x) << 14 | (5130 / 8 + z - 5) << 3;
			}
		}
		Surroundings surroundings = around(scene(6000, 200, -1, chunks));
		assertEquals("lavacave", surroundings.moodAt(MIDDLE, MIDDLE).name);
		assertArrayEquals(mood("lavacave").air, surroundings.airAround(MIDDLE, MIDDLE), 1e-4f);
	}

	@Test
	public void bordersAreGradual()
	{
		// Walk from Lumbridge Castle straight into the swamp in steps of a quarter tile
		Surroundings surroundings = around(scene(3170, 3140, -1, null));
		float[] air = null, fog = new float[Mood.FOG_SIZE], before = new float[Mood.FOG_SIZE];
		for (float z = 90; z > 20; z -= 0.25f)
		{
			float[] now = surroundings.airAround(30 * 128, z * 128);
			surroundings.sample(30 * 128, z * 128, fog);
			if (air != null)
			{
				assertArrayEquals(air, now, 0.5f);
				assertEquals(before[Mood.MIST], fog[Mood.MIST], 0.15f);
			}
			air = now;
			System.arraycopy(fog, 0, before, 0, fog.length);
		}
		// The mist of a swamp hardly ever leaves
		float full = mood("swamp").fog[Mood.MIST];
		assertTrue(fog[Mood.MIST] > 0.8f * full && fog[Mood.MIST] <= full + 0.01f);
		air[Mood.FAR + 3] = mood("swamp").air[Mood.FAR + 3];
		assertArrayEquals(mood("swamp").air, air, 0.01f);
	}

	@Test
	public void waterHasALittleMoreMistThanTheLand()
	{
		float[] land = new float[Mood.FOG_SIZE], moat = new float[Mood.FOG_SIZE];
		// In the jungle, where some mist always hangs
		around(scene(2748, 2948, -1, null)).sample(MIDDLE, MIDDLE, land);
		around(scene(2748, 2948, 1, null)).sample(MIDDLE, MIDDLE, moat);
		assertEquals(1.4f, moat[Mood.MIST] / land[Mood.MIST], 0.01f);
		assertEquals(land[Mood.BANKS], moat[Mood.BANKS], 0);
	}

	/** Otherwise the fog in the distance would change at once when the map loads further. */
	@Test
	public void theFogGoesOnBeyondTheLoadedMap()
	{
		Scene scene = scene(3222 - 52, 3240 - 52, 130, null);
		for (Tile[] column : scene.getExtendedTiles()[0])
		{
			Arrays.fill(column, 0, Surroundings.OFFSET, null);
			Arrays.fill(column, Surroundings.OFFSET + Constants.SCENE_SIZE, SIZE, null);
		}
		float[] before = new float[Mood.FOG_SIZE], after = new float[Mood.FOG_SIZE];
		around(scene).sample(MIDDLE, 125 * 128, before);
		Surroundings further = new Surroundings(moods, map);
		further.build(scene(3222 - 52, 3240 - 52, 130, null), 0, 40, -1);
		further.sample(MIDDLE, 125 * 128, after);
		assertArrayEquals(after, before, 0.01f);
	}

	/** Two thirds of the time and places are clear, and it changes too slowly to see. */
	@Test
	public void mistComesAndGoes()
	{
		int clear = 0, thick = 0, total = 0;
		for (int x = 1100; x < 3900; x += 37)
		{
			for (int y = 2500; y < 4000; y += 41)
			{
				double minutes = 29_000_000 + (x * 31 + y * 17) % 5000;
				float now = Surroundings.misty(x, y, minutes, 0);
				clear += now < 0.1f ? 1 : 0;
				thick += now > 0.7f ? 1 : 0;
				total++;
				assertEquals(now, Surroundings.misty(x, y, minutes + 1 / 12.0, 0), 0.05f);
				assertEquals(now, Surroundings.misty(x + 1, y, minutes, 0), 0.12f);
				assertTrue(Surroundings.misty(x, y, minutes, 1) >= now);
			}
		}
		assertTrue("clear " + clear + " of " + total, clear > 0.6 * total && clear < 0.8 * total);
		assertTrue("thick " + thick + " of " + total, thick > 0.08 * total && thick < 0.25 * total);
	}

	/** Also where mist hangs around a castle, its courtyard should not feel like a smokehouse. */
	@Test
	public void courtyardsStayClear()
	{
		Scene scene = scene(2748, 2948, -1, null);
		float[] open = new float[Mood.FOG_SIZE], yard = new float[Mood.FOG_SIZE];
		Surroundings place = new Surroundings(moods, map);
		for (double minutes = 0; open[Mood.MIST] < 1.5f && minutes < 2000; minutes += 5)
		{
			place.minutes = minutes;
			place.build(scene, 0, 0, -1);
			place.sample(MIDDLE, MIDDLE, open);
		}
		// Walls and towers of 5 tiles deep around a yard of 14 x 14
		for (int x = -12; x < 12; x++)
		{
			for (int z = -12; z < 12; z++)
			{
				if (Math.max(Math.abs(x), Math.abs(z)) >= 7)
				{
					scene.getExtendedTileSettings()[0][Surroundings.OFFSET + 52 + x][Surroundings.OFFSET + 52 + z] = Constants.TILE_FLAG_UNDER_ROOF;
				}
			}
		}
		place.build(scene, 0, 0, -1);
		place.sample(MIDDLE, MIDDLE, yard);
		assertTrue(open[Mood.MIST] + " open, " + yard[Mood.MIST] + " in the yard", open[Mood.MIST] >= 1.5f && yard[Mood.MIST] < 0.35f * open[Mood.MIST]);
		assertEquals(open[Mood.HAZE], yard[Mood.HAZE], 0.1f);
	}

	private static float light(float[] frame, int at)
	{
		return 0.21f * frame[at] + 0.72f * frame[at + 1] + 0.07f * frame[at + 2];
	}

	/** A cave is never brighter behind its walls than inside. */
	@Test
	public void theEmptinessAroundACaveIsDark()
	{
		for (Mood mood : moods)
		{
			float light = light(mood.air, Mood.SKY);
			assertTrue(mood.name, !mood.cave || light < 0.021f && light(mood.air, Mood.TOP) < light);
		}
	}

	/** Blue at the top, and haze that begins with that blue and is darker than the sky behind it. */
	@Test
	public void clearAreasHaveABlueSky()
	{
		for (String name : new String[]{"meadow", "city", "village", "harbor", "woods", "sea", "jungle", "karamja", "savanna", "fortis", "alkharid", "snow", "elven", "prifddinas"})
		{
			float[] air = mood(name).air;
			assertTrue(name, air[Mood.TOP + 2] > 1.5f * air[Mood.TOP] && air[Mood.NEAR + 2] > 1.5f * air[Mood.NEAR]);
			assertTrue(name, light(air, Mood.NEAR) < 0.7f * light(air, Mood.SKY));
		}
	}

	/** RuneLite turns off its Skybox plugin next to this one, so every area has the color that it would get there. */
	@Test
	public void areasHaveTheSkyOfTheSkyboxPlugin()
	{
		int[] boxes = {0x83CEE0, 0x83CEE0, 0x7B84A0, 0xB9D6FF, 0x57847D, 0x57847D, 0x83CEE0, 0x83CEE0, 0xA9DAE7};
		String[] names = {"karamja", "karamjavolcano", "trollheim", "city", "swamp", "haunted", "desert", "alkharid", "prifddinas"};
		for (int i = 0; i < names.length; i++)
		{
			for (int c = 0; c < 3; c++)
			{
				float box = Mood.linear(boxes[i] >> 16 - 8 * c);
				assertEquals(names[i], box * (0.4f + 0.6f * box), mood(names[i]).air[Mood.TOP + c], 1e-4f);
			}
		}
	}

	@Test
	public void pvpAndInstancesHaveTheirOwnSetting()
	{
		for (boolean instance : new boolean[]{false, true})
		{
			for (int varbit : new int[]{0, 1})
			{
				Client client = fake(Client.class, Map.of("getTopLevelWorldView", fake(WorldView.class, Map.of("isInstance", instance)), "getVarbitValue", varbit));
				assertEquals(instance || varbit == 1, Renderer.isDangerous(client));
			}
		}
	}

	@Test
	public void banksAreOnlyDrawnWhereThereAreAny()
	{
		Surroundings place = new Surroundings(moods, map);
		for (String name : new String[]{"city", "swamp", "city"})
		{
			place.build(scene(3222 - 52, 3218 - 52, -1, null), 0, 0, Mood.indexOf(moods, name));
			assertEquals(name.equals("swamp"), place.banks);
		}
	}

	/** A cave is black where the Skybox plugin has no color for it, and only there. */
	@Test
	public void cavesWithoutAColorAreBlack()
	{
		// Guardians of the Rift, God Wars, Tears of Guthix, Keldagrim and Corporeal Beast. Then Taverley, Varrock sewers, Zanaris and the Abyss.
		int[][] places = {{3615, 9500}, {2880, 5310}, {3250, 9510}, {2870, 10190}, {2990, 4380}, {2900, 9810}, {3230, 9890}, {2412, 4434}, {3040, 4835}};
		for (int i = 0; i < places.length; i++)
		{
			float[] air = around(scene(places[i][0] - 52, places[i][1] - 52, -1, null)).airAround(MIDDLE, MIDDLE);
			float light = light(air, Mood.SKY);
			assertTrue(places[i][0] + ", " + places[i][1] + ": " + light, i < 5 ? light < 1e-3f : light > 4e-3f);
		}
	}

	/** Emptiness is a missing tile, a hidden one or a pitch black one. */
	@Test
	public void mistEndsWhereTheFloorOfACaveEnds()
	{
		Tile floor = tile(0x1234), hidden = tile(12345678), black = tile(0x1200);
		for (Tile empty : new Tile[]{null, hidden, black})
		{
			// The abyss, with a floor in the west half only
			Scene scene = scene(3040 - 52, 4835 - 52, -1, null);
			Tile[][] tiles = scene.getExtendedTiles()[0];
			for (int x = 0; x < SIZE; x++)
			{
				Arrays.fill(tiles[x], x < Surroundings.OFFSET + 52 ? floor : empty);
			}
			float[] inside = new float[Mood.FOG_SIZE], edge = new float[Mood.FOG_SIZE], outside = new float[Mood.FOG_SIZE];
			Surroundings abyss = around(scene);
			abyss.sample(40 * 128, MIDDLE, inside);
			abyss.sample(52 * 128, MIDDLE, edge);
			abyss.sample(64 * 128, MIDDLE, outside);
			assertEquals(mood("abyss").fog[Mood.MIST], inside[Mood.MIST], 0.01f);
			assertTrue(edge[Mood.MIST] > 0.2f * inside[Mood.MIST] && edge[Mood.MIST] < 0.8f * inside[Mood.MIST]);
			assertEquals(0, outside[Mood.MIST] + outside[Mood.BANKS] + outside[Mood.HAZE], 1e-4f);
		}
	}

	/** Guardians of the Rift is open ground on all sides, the basement of the Wizards' Tower is mostly emptiness. */
	@Test
	public void anArenaIsMoreOpenThanARoomOrATunnel()
	{
		float[] open = new float[3];
		int[] halfWidth = {200, 12, 3};
		for (int kind = 0; kind < 3; kind++)
		{
			Scene scene = scene(3615 - 52, 9500 - 52, -1, null);
			Tile[][] tiles = scene.getExtendedTiles()[0];
			for (int x = 0; x < SIZE; x++)
			{
				for (int z = 0; z < SIZE; z++)
				{
					int dx = Math.abs(x - Surroundings.OFFSET - 52), dz = Math.abs(z - Surroundings.OFFSET - 52);
					tiles[x][z] = dx <= halfWidth[kind] && (kind == 2 || dz <= halfWidth[kind]) ? tile(0x1234) : null;
				}
			}
			open[kind] = around(scene).airAround(MIDDLE, MIDDLE)[Mood.OPEN];
		}
		assertEquals(1, open[0], 0.01f);
		assertTrue("room " + open[1], open[1] < 0.45f);
		assertTrue("tunnel " + open[2], open[2] < 0.45f);
	}

	private static Tile tile(int color)
	{
		return fake(Tile.class, Map.of("getSceneTilePaint", fake(SceneTilePaint.class, Map.of("getTexture", -1, "getNeColor", color))));
	}

	@Test
	public void thereIsNoMistUnderARoof()
	{
		Scene scene = scene(3170, 3140, -1, null);
		for (byte[] column : scene.getExtendedTileSettings()[0])
		{
			Arrays.fill(column, (byte) Constants.TILE_FLAG_UNDER_ROOF);
		}
		float[] fog = new float[Mood.FOG_SIZE];
		around(scene).sample(MIDDLE, MIDDLE, fog);
		assertEquals(0, fog[Mood.MIST], 0);
	}

	/** Fog that is brighter than the things behind it costs contrast. */
	@Test
	public void everyMoodIsCompleteAndNotTooBright()
	{
		for (Mood mood : moods)
		{
			if (mood.name.equals("water"))
			{
				continue;
			}
			assertTrue(mood.name, mood.fog[Mood.MIST] >= 0 && mood.fog[Mood.HAZE] > 0);
			float light = 0.21f * mood.fog[0] + 0.72f * mood.fog[1] + 0.07f * mood.fog[2];
			assertTrue(mood.name + " is too bright", light < 0.5f);
		}
	}

	/** A clear day is where everything starts from. An area has to earn its mist. */
	@Test
	public void townsAndOpenLandAreAlwaysClear()
	{
		for (String name : new String[]{"meadow", "city", "village", "savanna", "fortis", "alkharid", "prifddinas"})
		{
			assertEquals(name, 0, mood(name).fog[Mood.MIST] + mood(name).fog[Mood.BANKS], 0);
		}
		// A forest is only misty now and then, and a swamp nearly always
		assertEquals(0, mood("woods").steady, 0);
		assertTrue(mood("woods").fog[Mood.MIST] < mood("swamp").fog[Mood.MIST] && mood("swamp").steady > 0.8f);
		assertTrue(mood("desert").fog[Mood.MIST] > 0);
		// A mood that is "like" another one keeps everything it does not change
		assertTrue(mood("alkharid").air[Mood.SKY + 2] > mood("desert").air[Mood.SKY + 2]);
		assertEquals(mood("desert").fog[Mood.STYLE], mood("alkharid").fog[Mood.STYLE], 0);
	}

	private Mood mood(String name)
	{
		return moods.get(Mood.indexOf(moods, name));
	}

	@SuppressWarnings("unchecked")
	private static <T> T fake(Class<T> type, Map<String, Object> answers)
	{
		return (T) Proxy.newProxyInstance(RegionTest.class.getClassLoader(), new Class[]{type}, (self, method, args) ->
		{
			Object answer = answers.get(method.getName());
			Class<?> r = method.getReturnType();
			return answer != null || !r.isPrimitive() ? answer : r == boolean.class ? (Object) false : (Object) 0;
		});
	}

	private static Scene scene(int baseX, int baseY, int texture, int[][][] chunks)
	{
		Tile tile = fake(Tile.class, Map.of("getSceneTilePaint", fake(SceneTilePaint.class, Map.of("getTexture", texture))));
		Tile[][][] tiles = new Tile[4][SIZE][SIZE];
		for (Tile[] column : tiles[0])
		{
			Arrays.fill(column, tile);
		}
		return fake(Scene.class, Map.of(
			"getExtendedTileSettings", new byte[4][SIZE][SIZE],
			"getExtendedTiles", tiles, "getTileHeights", new int[4][SIZE][SIZE], "getOverlayIds", new short[4][SIZE][SIZE],
			"getBaseX", baseX, "getBaseY", baseY, "isInstance", chunks != null,
			"getInstanceTemplateChunks", chunks == null ? new int[4][13][13] : chunks));
	}
}
