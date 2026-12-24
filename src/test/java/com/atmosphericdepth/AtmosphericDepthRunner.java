package com.atmosphericdepth;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class AtmosphericDepthRunner
{
	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(AtmosphericDepthPlugin.class);
		RuneLite.main(args);
	}
}
