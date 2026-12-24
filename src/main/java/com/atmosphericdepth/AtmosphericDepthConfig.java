package com.atmosphericdepth;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup("atmosphericdepth")
public interface AtmosphericDepthConfig extends Config
{
	@Range(max = 300)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "density", name = "Density", position = 0,
		description = "How thick the fog is. Each area has its own amount, this scales all of them. 0% is no fog at all."
	)
	default int density()
	{
		return 50;
	}

	@Range(max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "clearView", name = "Clear center", position = 1,
		description = "Keeps fog away from the center of the screen. 100% is completely clear around your character."
	)
	default int clearCenter()
	{
		return 90;
	}

	@Range(min = 50, max = 300)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "clearSize", name = "Clear size", position = 2,
		description = "How large the clear area around your character is. It grows when you zoom out."
	)
	default int clearSize()
	{
		return 100;
	}

	@Range(max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "groundMist", name = "Ground mist", position = 3,
		description = "The drifting mist on the ground and above water. 0% leaves only the calm haze in the distance."
	)
	default int groundMist()
	{
		return 60;
	}

	@Range(max = 200)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "godRays", name = "God rays", position = 4,
		description = "How strongly light falls through the fog"
	)
	default int godRays()
	{
		return 100;
	}

	@Range(max = 300)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "wind", name = "Wind", position = 5,
		description = "How fast the mist drifts. 0% holds it still."
	)
	default int wind()
	{
		return 100;
	}

	@Range(max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(
		keyName = "danger", name = "PvP and instances", position = 6,
		description = "How much of the fog stays in the Wilderness, in other PvP areas and in instances such as raids and boss fights. "
			+ "100% is the same as everywhere, 0% is no fog."
	)
	default int danger()
	{
		return 100;
	}
}
