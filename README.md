# Atmospheric Depth

Fog, haze and a sky for Old School RuneScape that fit every area of the game: a clear day in Ardougne, drifting mist on the sea,
thick banks in Lumbridge Swamp, dust in the desert and embers on the horizon of the Wilderness.

**Only the air changes.** Models, textures, lighting and colors of the game stay exactly as they are, and with the standard
settings nothing changes within about ten tiles of your character.

![Morytania without and with Atmospheric Depth](images/morytania.jpg)

| ![The Wilderness without and with Atmospheric Depth](images/wilderness.jpg) | ![Lumbridge without and with Atmospheric Depth](images/lumbridge.jpg) |
|---|---|

The same spot and the same settings on both sides, with this plugin on its standard settings and the draw distance of the GPU plugin
at 128. The pictures are only cropped, resized and labeled.

## Requirements

- The **GPU** plugin has to be on. This plugin draws on top of it.
- **117 HD** and other renderers have to be off, because they replace the GPU plugin.
- RuneLite turns off the **Skybox** plugin when you turn on Atmospheric Depth, which draws a sky in the same colors, with a horizon
  that fits with the fog.

## Settings

- **Density**: scales the fog of all areas. The standard is 50%. Each area has its own amount.
- **Clear center**: how clear the area around your character is.
- **Clear size**: how large that area is.
- **Ground mist**: the drifting mist on the ground and above water. The standard is 60%. 0% leaves only the calm haze in the
  distance.
- **God rays**: how strongly light falls through the fog, and the glow around the sun.
- **Wind**: how fast the mist drifts. 0% holds it still.
- **PvP and instances**: how much of the fog stays in the Wilderness, in other PvP areas and in instances such as raids and boss
  fights. 100% is the same as everywhere, 0% is no fog. Your own house is an instance too.

For tired or sensitive eyes: Clear center 100%, Ground mist 0%, God rays 0% and Wind 0%.

## Good to know

- Mist comes and goes. A forest is clear about two thirds of the time, a swamp hardly ever. Everyone sees the same weather,
  because it follows the clock.
- `::atmosphere` in the chat shows the mood of where you stand and how long your graphics card needs for the fog of one frame.
- `::atmosphere swamp` shows a mood without traveling there. A wrong name gives you the list, and `::atmosphere region` goes back
  to normal.
- If anything goes wrong, the plugin steps aside and the GPU plugin carries on alone.

## How it works

The plugin wraps the public `DrawCallbacks` interface. The GPU plugin draws the solid world as usual. Then this plugin:

1. Copies the picture and its depth.
2. Draws one triangle over the screen with `fog.frag`. For each pixel it walks from the camera to the surface twice: in four
   steps for the haze and the soft mist, and in five to fourteen short ones through the low layer that the banks are in. Those
   have a real top, a sunny side and a shaded side. It works out exactly how much mist lies on every step. There is no fog volume,
   no compute shader and no memory of the previous frame, because the game has no realtime light that would need them.
3. Lets the GPU plugin draw see-through things, like portals and glass. Those have no depth, so they get the GPU plugin's own flat
   fog, set to the right color and amount per zone of 8 x 8 tiles.

### Performance

- **One pass over the finished picture.** The cost follows the resolution of the screen, and not how many players, NPCs or objects are
  in view.
- **No work where it would not show.** Pixels in the clear area around your character stop right away. Banks are only looked for when
  there are any in the loaded map, and looking down takes five steps instead of fourteen.
- **Hardly any work for the processor.** The colors of every area are worked out once, at the start. A frame then takes a few
  thousandths of a millisecond, and the weather about 1.5 ms once every five seconds.
- **Measured** with the same shader in test scenes, on integrated Intel graphics at 2560 x 1440: 2.2 ms per frame in a city, 2.9 ms
  at sea and 4.2 ms in a swamp. `::atmosphere` shows the number for your own computer.
- **It grows without code.** The whole world is two small pictures of 26 KB together, and 40 moods in one text file. A new area is a
  few pixels of paint, and until then it simply gets a clear day.

### The rules of the air

- **A clear day is where everything starts from**, and an area has to earn its mist. Towns and open land have none.
- **Haze is always there and gives depth.** It only shows in the distance, where it runs from a deep color to that of the sky right
  behind it, so it never outshines the sky. It takes on some of the color behind it, and muted colors get richer, so a green forest
  stays green.
- **Mist comes and goes** in patches of about 100 tiles wide that last about 20 minutes. It gathers in low ground, hardly gets in
  between buildings, and there is none under a roof. Rivers and moats have a little more than the land around them.
- **Underground the color is only in the mist.** The emptiness around a cave is dark, and black in the same places as with the
  Skybox plugin. Mist ends where the floor ends. In a tunnel light starts to fade at 15 tiles and is gone at 36. In an open cave,
  with floor all around, it reaches almost three times further.

### Changing the look

Everything is in `src/main/resources/com/atmosphericdepth`. Restart to see a change.

- `moods.json` has one line per mood. A mood that is `like` another one only names what is different.

  | Name | Meaning |
  |---|---|
  | `map` | The color of the mood in the two maps |
  | `box` | The color of the sky |
  | `sky`, `replace` | The color of the horizon, and how much of it replaces that of the sky, from 0 to 1 |
  | `sun` | The color of the light towards the sun |
  | `fog` | The color of the mist and the banks |
  | `haze`, `mist` | How much haze hangs in the air, and how much of the soft mist of nine tiles tall. 1 is a light amount |
  | `banks` | How many low, pale banks drift over the ground. 1 is a swamp |
  | `steady` | How much of the mist never leaves, from 0 to 1 |
  | `style` | The shape of the banks, from broad (0) to frayed (1). Everything above 1 is streaks along the wind |
  | `wind` | In tiles per second |
  | `textures`, `overlays` | The ground that belongs to this mood, for water and lava |
  | `cave`, `ownWater` | Whether the rules for underground apply, and whether water keeps the mood of the land |

- `surface.png` shows which mood belongs where, 4 x 4 tiles per pixel. `underground.png` does the same for caves, 8 x 8 tiles per
  pixel. Paint in them with a hard pencil without smooth edges.
- `dark.png` shows where the emptiness around a cave is black, on the same scale as `underground.png`.
- `noise.png` has three patterns that repeat without a seam. Red says where the banks are, green tears them into wisps and blue
  rounds their tops. They drift at different speeds, so the banks slowly change their shape.

## Try it from the source

1. Install a Java 11 JDK, for example Temurin 11.
2. Open `start.bat`, or run `./gradlew run` on Mac and Linux. RuneLite starts in developer mode with Atmospheric Depth in the plugin list.
3. Click **Jagex Accounts** in the sidebar, add your account and pick a character.

## Credits

- The borders in the two maps are based on the area list of [117 HD](https://github.com/117HD/RLHD).
- The colors of the sky and `dark.png` are based on the Skybox plugin of [RuneLite](https://github.com/runelite/runelite).
- Both have the same license as this plugin, see `LICENSE`.
