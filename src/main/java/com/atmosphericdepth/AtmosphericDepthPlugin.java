package com.atmosphericdepth;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.util.List;
import java.util.stream.Collectors;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.hooks.DrawCallbacks;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.gpu.GpuPlugin;

@Slf4j
@PluginDescriptor(
	name = "Atmospheric Depth",
	description = "Atmospheric depth: fog, haze and a sky that fit every area of the game, on top of the GPU plugin",
	tags = {"fog", "mist", "volumetric", "depth", "immersion", "sky", "atmosphere", "god rays", "gpu", "graphics"},
	// Atmospheric Depth draws a sky that fits with its fog
	conflicts = "Skybox"
)
public class AtmosphericDepthPlugin extends Plugin
{
	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private AtmosphericDepthConfig config;

	@Inject
	private Gson gson;

	private List<Mood> moods;
	private Surroundings surroundings;
	private FrameHook hook;
	private Renderer renderer;
	private boolean failed;
	private boolean explained;

	@Provides
	AtmosphericDepthConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(AtmosphericDepthConfig.class);
	}

	@Override
	protected void startUp()
	{
		failed = false;
		explained = false;
		moods = Mood.loadAll(gson);
		surroundings = new Surroundings(moods, new RegionMap(moods));
	}

	@Override
	protected void shutDown()
	{
		clientThread.invoke(this::detach);
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		DrawCallbacks active = client.getDrawCallbacks();
		if (hook != null && active != hook)
		{
			// The GPU plugin was turned off or restarted, which also closes the OpenGL context
			renderer = null;
			hook = null;
		}
		if (hook != null || failed)
		{
			return;
		}
		if (active instanceof GpuPlugin)
		{
			renderer = new Renderer(client, config, surroundings);
			hook = new FrameHook(active, renderer, this::fail);
			client.setDrawCallbacks(hook);
			log.debug("Attached to the GPU plugin");
		}
		else if (!explained && client.getGameState() == GameState.LOGGED_IN)
		{
			explained = true;
			say(active == null
				? "Atmospheric Depth needs the GPU plugin. Turn it on in the plugin list."
				: "Atmospheric Depth only works with the GPU plugin. Turn off 117 HD or other renderers and turn on GPU.");
		}
	}

	@Subscribe
	public void onCommandExecuted(CommandExecuted event)
	{
		if (!event.getCommand().equalsIgnoreCase("atmosphere"))
		{
			return;
		}
		if (hook == null)
		{
			say("Atmospheric Depth is not running.");
		}
		else if (event.getArguments().length == 0)
		{
			say(String.format("Atmospheric Depth: %s, %.2f ms per frame.",
				surroundings.moodAt(client.getCameraFocalPointX(), client.getCameraFocalPointZ()).name, renderer.millis));
		}
		else
		{
			preview(event.getArguments()[0]);
		}
	}

	private void preview(String name)
	{
		int mood = Mood.indexOf(moods, name);
		if (mood < 0 && !name.equalsIgnoreCase("region"))
		{
			String names = moods.stream().map(m -> m.name).collect(Collectors.joining(", "));
			say("Atmospheric Depth has no mood called " + name + ". Choose from: region, " + names);
			return;
		}
		renderer.fixedMood = mood;
		say(mood < 0 ? "Atmospheric Depth follows the area again." : "Atmospheric Depth shows " + moods.get(mood).name + ". Type ::atmosphere region to go back.");
	}

	private void detach()
	{
		if (hook == null)
		{
			return;
		}
		if (client.getDrawCallbacks() == hook)
		{
			client.setDrawCallbacks(hook.gpu);
			renderer.destroy();
		}
		hook = null;
		renderer = null;
	}

	/** An error in here should never cost someone their game, so step aside and let the GPU plugin carry on. */
	private void fail(Throwable error)
	{
		log.error("Atmospheric Depth stopped", error);
		failed = true;
		clientThread.invokeLater(() ->
		{
			detach();
			say("Atmospheric Depth stopped because of an error: " + String.valueOf(error.getMessage()).split("\n")[0]);
		});
	}

	private void say(String message)
	{
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, null);
		}
	}
}
