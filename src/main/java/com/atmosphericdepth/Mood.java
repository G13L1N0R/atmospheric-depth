package com.atmosphericdepth;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The atmosphere of one kind of area, one line in moods.json. The fog stays with the place it lies on,
 * the air belongs to wherever the player is. Both are plain numbers, so moods blend by averaging them.
 */
final class Mood
{
	/** The order of the two layers that fog.frag reads. The ground is filled in per place. */
	static final int COLOR = 0, MIST = 3, GROUND = 4, BANKS = 5, HAZE = 6, STYLE = 7, FOG_SIZE = 8;
	/** The same order as the rows in fog.frag, from the sky on. How open a cave is gets filled in per place. */
	static final int SKY = 0, WIND = 3, TOP = 4, CAVE = 7, SUN = 8, OPEN = 11, FAR = 12, NEAR = 16, AIR_SIZE = 19;
	/** The brightest that the emptiness around a cave gets. */
	private static final float VOID = 0.02f;

	final String name;
	/** The color of this mood in surface.png and underground.png. */
	final int map;
	final boolean cave;
	/** Water in this area keeps the mood of the land, with more mist. */
	final boolean ownWater;
	/** How much of the mist is always there, from 0 to 1. The rest comes and goes. */
	final float steady;
	final int[] textures, overlays;
	final float[] fog = new float[FOG_SIZE];
	final float[] air = new float[AIR_SIZE];

	private Mood(String name, Line line)
	{
		this.name = name;
		map = Integer.decode(line.map);
		cave = line.cave;
		ownWater = line.ownWater || line.cave;
		steady = line.steady;
		textures = line.textures;
		overlays = line.overlays;

		putColor(fog, COLOR, line.fog);
		fog[MIST] = line.mist;
		fog[BANKS] = line.banks;
		fog[HAZE] = line.haze;
		fog[STYLE] = line.style;

		air[WIND] = line.wind * 128;
		air[CAVE] = cave ? 1 : 0;
		putColor(air, SUN, line.sun);
		// The mist in front of the sky: its color and how much. A cave has no sky.
		putColor(air, FAR, line.fog);
		air[FAR + 3] = cave ? 0 : line.mist;
		setSky(line);
	}

	/** What lies behind the world: the color of the sky at the top, and at the horizon the one of the area mixed in. */
	private void setSky(Line line)
	{
		float[] box = new float[3], own = new float[3];
		putColor(box, 0, line.box);
		putColor(own, 0, line.sky);
		float light = Math.max(brightness(box, 0), 1e-6f), ownLight = Math.max(brightness(own, 0), 1e-6f);
		for (int i = 0; i < 3; i++)
		{
			// Underground the color belongs in the mist, and the emptiness around the world is dark
			air[SKY + i] = cave
				? Math.min(0.5f * light, VOID) * (own[i] / ownLight + box[i] / light) / 2
				: box[i] + (own[i] - box[i]) * line.replace;
			air[TOP + i] = cave ? 0.2f * air[SKY + i] : box[i] * (0.4f + 0.6f * box[i]);
		}
		// Haze begins deep and rich: with the blue of the sky above in a clear area, and with the color of the air in others.
		// A clear area has a light horizon that only touches the sky, unlike the dust of the desert.
		boolean clear = !cave && ownLight > 0.44f && line.replace < 0.7f;
		float day = brightness(air, SKY), square = Math.max(0.21f * air[0] * air[0] + 0.72f * air[1] * air[1] + 0.07f * air[2] * air[2], 1e-6f);
		for (int i = 0; i < 3; i++)
		{
			float sky = air[SKY + i];
			air[NEAR + i] = 0.6f * (clear ? air[TOP + i] : Math.max(0, 1.5f * sky * sky * day / square - 0.5f * sky));
		}
	}

	static List<Mood> loadAll(Gson gson)
	{
		JsonObject lines;
		try (Reader reader = new InputStreamReader(Mood.class.getResourceAsStream("moods.json"), StandardCharsets.UTF_8))
		{
			lines = gson.fromJson(reader, JsonObject.class);
		}
		catch (IOException ex)
		{
			throw new IllegalStateException(ex);
		}
		List<Mood> moods = new ArrayList<>();
		for (Map.Entry<String, JsonElement> entry : lines.entrySet())
		{
			JsonObject line = entry.getValue().getAsJsonObject();
			if (line.has("like"))
			{
				JsonObject merged = lines.getAsJsonObject(line.get("like").getAsString()).deepCopy();
				merged.remove("textures");
				merged.remove("overlays");
				line.entrySet().forEach(e -> merged.add(e.getKey(), e.getValue()));
				line = merged;
			}
			moods.add(new Mood(entry.getKey(), gson.fromJson(line, Line.class)));
		}
		return moods;
	}

	static int indexOf(List<Mood> moods, String name)
	{
		for (int i = 0; i < moods.size(); i++)
		{
			if (moods.get(i).name.equalsIgnoreCase(name))
			{
				return i;
			}
		}
		return -1;
	}

	/** The shader adds up light, so colors have to be linear. */
	private static void putColor(float[] out, int at, String hex)
	{
		int rgb = Integer.decode(hex);
		for (int i = 0; i < 3; i++)
		{
			out[at + i] = linear(rgb >> 16 - 8 * i);
		}
	}

	static float brightness(float[] color, int at)
	{
		return 0.21f * color[at] + 0.72f * color[at + 1] + 0.07f * color[at + 2];
	}

	static float linear(int channel)
	{
		return (float) Math.pow((channel & 0xFF) / 255.0, 2.2);
	}

	/** One line of moods.json, with what a missing entry means. The names are explained in README.md. */
	private static final class Line
	{
		String map, fog = "#000000", sun = "#000000", box = "#000000", sky = "#000000";
		float replace, mist, banks, haze, steady = 1, style, wind;
		boolean cave, ownWater;
		int[] textures = {}, overlays = {};
	}
}
