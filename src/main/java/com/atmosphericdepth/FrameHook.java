package com.atmosphericdepth;

import java.util.Set;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;
import net.runelite.api.GameObject;
import net.runelite.api.Model;
import net.runelite.api.Projection;
import net.runelite.api.Renderable;
import net.runelite.api.Scene;
import net.runelite.api.TileObject;
import net.runelite.api.WorldView;
import net.runelite.api.hooks.DrawCallbacks;

/**
 * Sits between the game and the GPU plugin. Every call goes straight through, and four of them do a little more:
 * the start of the world, the moment its solid part is done, see-through models and see-through zones.
 */
@RequiredArgsConstructor
final class FrameHook implements DrawCallbacks
{
	@Delegate(types = DrawCallbacks.class, excludes = Extended.class)
	final DrawCallbacks gpu;
	private final Renderer renderer;
	private final Consumer<Throwable> onError;
	private boolean broken;

	private void safely(Scene scene, Runnable work)
	{
		if (broken || scene.getWorldViewId() != WorldView.TOPLEVEL)
		{
			return;
		}
		try
		{
			work.run();
		}
		catch (RuntimeException ex)
		{
			broken = true;
			onError.accept(ex);
		}
	}

	@Override
	public void preSceneDraw(
		Scene scene, Projection projection, float cameraX, float cameraY, float cameraZ, float pitch, float yaw,
		int minLevel, int level, int maxLevel, Set<Integer> hideRoofIds)
	{
		gpu.preSceneDraw(scene, projection, cameraX, cameraY, cameraZ, pitch, yaw, minLevel, level, maxLevel, hideRoofIds);
		safely(scene, () -> renderer.beginWorld(scene, cameraX, cameraY, cameraZ, pitch, yaw));
	}

	@Override
	public void drawPass(Projection projection, Scene scene, int pass)
	{
		gpu.drawPass(projection, scene, pass);
		if (pass == DrawCallbacks.PASS_OPAQUE)
		{
			safely(scene, renderer::drawFog);
		}
	}

	@Override
	public void drawZoneAlpha(Projection projection, Scene scene, int level, int zx, int zz)
	{
		renderer.seeThrough.prepareZone(projection, scene, zx, zz);
		gpu.drawZoneAlpha(projection, scene, level, zx, zz);
	}

	@Override
	public void drawTemp(Projection projection, Scene scene, GameObject object, Model model, int orient, int x, int y, int z)
	{
		gpu.drawTemp(projection, scene, object, model, orient, x, y, z);
		renderer.seeThrough.addModel(scene, model, x, y, z);
	}

	@Override
	public void drawDynamic(int thread, Projection projection, Scene scene, TileObject object, Renderable renderable, Model model, int orient, int x, int y, int z)
	{
		gpu.drawDynamic(thread, projection, scene, object, renderable, model, orient, x, y, z);
		renderer.seeThrough.addModel(scene, model, x, y, z);
	}

	@Override
	public void swapScene(Scene scene)
	{
		gpu.swapScene(scene);
		safely(scene, renderer::sceneChanged);
	}

	/** The calls written out above. Lombok passes on all others, also ones that RuneLite adds later. */
	private interface Extended
	{
		void preSceneDraw(Scene scene, Projection projection, float x, float y, float z, float pitch, float yaw, int min, int level, int max, Set<Integer> roofs);

		void drawPass(Projection projection, Scene scene, int pass);

		void drawZoneAlpha(Projection projection, Scene scene, int level, int zx, int zz);

		void drawTemp(Projection projection, Scene scene, GameObject object, Model model, int orient, int x, int y, int z);

		void drawDynamic(int thread, Projection projection, Scene scene, TileObject object, Renderable renderable, Model model, int orient, int x, int y, int z);

		void swapScene(Scene scene);
	}
}
