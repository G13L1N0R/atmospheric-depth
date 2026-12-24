#version 330 core

// All of the fog, in one pass.
//
// The game has no realtime light, so there is nothing to trace through the air. That leaves a sum:
// a few steps from the camera to the surface, each with the exact amount of mist between its two heights.
// Nothing is remembered from the previous frame, so nothing can smear.
//
// Axes of the game: x points east, y points DOWN, z points north. A tile is 128 units wide.

in vec2 screen;
out vec4 result;

uniform sampler2D picture;
uniform sampler2D depths;
uniform sampler2DArray places;  // color, mist | height of the ground, banks, haze, style of the banks
uniform sampler2D noise;        // broad banks, wisps, the puffs of a cloud

layout(std140) uniform Frame {
	vec4 camera;   // w: height of the point that the camera looks at, which is the player
	vec4 forward;  // a pixel looks along forward + x * right + y * up, w: 1 if depths run from 0 to 1
	vec4 right;    // w: strength of the god rays
	vec4 up;       // w: 1 if the game's own background stays
	vec4 player;   // x and z, radius of the clear area, how much fog stays in it
	vec4 edges;    // west, south, east, north
	vec4 drift;    // offset of broad banks and wisps
	vec4 drift2;   // offset of the streaks, density of mist and haze
	vec4 sky;      // the horizon, w: width of the edge of the world
	vec4 top;      // the sky straight above, w: 1 underground, where it gets dark below the world too
	vec4 sun;      // w: density of the banks
	vec4 far;      // color and density of the mist in front of the sky
	vec4 near;     // the haze where it begins
	vec4 lit;      // x: where the light of a cave starts to fade, y: where it is gone
};

const int STEPS = 4, BANK_STEPS = 14;
const float TOP = 9.0 * 128.0;    // the soft mist ends this high above the ground
const float CREST = 3.8 * 128.0;  // the tallest banks
const float EDGE = 0.85;          // the soft top of a bank, as a part of that
const vec3 TO_SUN = vec3(-0.765, -0.469, -0.442);

vec3 toLinear(vec3 c) { return pow(c, vec3(2.2)); }
vec3 toScreen(vec3 c) { return pow(c, vec3(1.0 / 2.2)); }

// Where a point of the world lies in the places texture, see Surroundings: 40 extra tiles on each side of 104
vec2 placeOf(vec2 p) { return (p / 128.0 + 40.0) / 184.0; }

// The mist from the ground up to a height. It is thickest on the ground and ends at its top, where the height is 1.
// Below the ground counts as on the ground.
float column(float height) {
	float above = 1.0 - clamp(height, 0.0, 1.0);
	return min(height, 0.0) + (1.0 - above * above * above) / 3.0;
}

// How high the banks reach at a spot, where 1 is the crest. The broad pattern says where they are, wisps fray them and
// puffs round their tops. The patterns drift at their own speed, so the banks keep changing their shape.
float bankTop(vec2 p, float amount, float style, float mip) {
	float start = 0.85 - 0.5 * amount;
	if (style > 1.0) {
		vec2 along = vec2(12.0 * p.x + 5.0 * p.y, 12.0 * p.y - 5.0 * p.x) / 13.0;
		return 0.8 * smoothstep(start, start + 0.6, textureLod(noise, along / vec2(12288.0, 4096.0) + drift2.xy, mip).g);
	}
	vec2 fine = textureLod(noise, p / 4096.0 + drift.zw, mip).gb - 0.5;
	float broad = textureLod(noise, p / 8192.0 + drift.xy + fine.x * vec2(0.02, -0.012), max(mip - 1.0, 0.0)).r;
	float cover = smoothstep(start - 0.25, start + 0.7, broad + 0.6 * (0.6 + style) * fine.x + 0.5 * fine.y);
	return cover * (0.62 + fine.y);
}

float brightness(vec3 c) { return dot(c, vec3(0.21, 0.72, 0.07)); }

// A richer version of a color, as bright as it was. Gray stays gray.
vec3 deeper(vec3 c, float much) {
	vec3 rich = c * c;
	return max(mix(c, rich * brightness(c) / max(brightness(rich), 1e-6), much), 0.0);
}

// A fixed pattern without visible structure, from 0 to 1
float grain() { return fract(52.98 * fract(dot(gl_FragCoord.xy, vec2(0.0671, 0.00584)))); }

// How much of the fog stays: next to none around the player and in the line of sight to the player, all of it further away
float clearing(vec2 p) {
	vec2 toCamera = camera.xz - player.xy, toPoint = p - player.xy;
	float along = clamp(dot(toPoint, toCamera) / max(dot(toCamera, toCamera), 1.0), 0.0, 1.0);
	float away = smoothstep(player.z, player.z * 2.4, length(toPoint - toCamera * along));
	return mix(player.w, 1.0, away);
}

// The sum of a value that is cut off at 0 and 1, from 0 up to there
float filled(float x) { return x < 1.0 ? 0.5 * max(x, 0.0) * max(x, 0.0) : x - 0.5; }

// The color of a bank where the ray enters it: bright high up and where it faces the sun, dark at its foot and behind
vec3 bankColor(vec3 p, vec4 shape, float mip) {
	float slope = bankTop(p.xz, shape.y, shape.w, mip) - bankTop(p.xz + 200.0 * TO_SUN.xz, shape.y, shape.w, mip);
	float bright = 0.5 * smoothstep(-0.33, 0.33, slope) + 0.5 * clamp((shape.x - p.y) / (0.7 * CREST), 0.0, 1.0);
	vec3 own = textureLod(places, vec3(placeOf(p.xz), 0.0), 0.0).rgb;
	own = mix(mix(own, vec3(brightness(own)), 0.4), sky.rgb, 0.25);
	return own * mix(0.52, 1.08, bright);
}

// Tears a bank into wisps that lean over with the height. This is what makes it mist and not a hill. On average it is about 1.
float torn(vec2 p, float height, float mip) {
	vec2 uv = (p + height * vec2(0.4, -0.3)) / (4096.0 / 3.0) + 3.0 * drift.zw;
	return 1.65 * smoothstep(-0.2, 1.0, textureLod(noise, uv, mip + 0.3).g);
}

// The low banks, which are clouds with a real top. rgb: their light, a: the part of the world that still shows through.
// The ray crosses the layer that they are in. From one step to the next it comes deeper below their tops, or out of them,
// nearly in a straight line. The mist on such a line is known exactly, so a few steps are enough.
vec4 banksAlong(vec3 path) {
	vec4 fog = vec4(0.0, 0.0, 0.0, 1.0);
	float reach = length(path), first = max(1.0 - CREST / max(abs(path.y), 1.0), 0.0);
	// Between two spots in the clear area everything is clear
	if (sun.w == 0.0 || max(clearing(camera.xz + path.xz * first), clearing(camera.xz + path.xz)) < 0.004)
		return fog;
	// Looking down, the way through this layer is short and needs fewer steps
	float layer = reach * (1.0 - first), shift = grain();
	int steps = int(clamp(layer / 150.0, 5.0, float(BANK_STEPS)));
	// No finer detail than the steps can follow, or the ray would jump over the shapes
	float part = (1.0 - first) / float(steps), mip = log2(layer / 224.0 + 1.0);
	float before = first, topBefore = 0.0, depthBefore = -1.0;
	vec3 light = vec3(0.0);
	for (int i = 0; i <= steps; i++) {
		// Every pixel takes its steps at slightly other spots, so that they do not show as stripes
		float now = first + part * max(float(i) - shift, 0.0);
		vec3 at = camera.xyz + path * now;
		vec4 shape = textureLod(places, vec3(placeOf(at.xz), 1.0), 0.0);
		float height = (shape.x - at.y) / CREST, clear = clearing(at.xz);
		// There is nothing to look up in the clear area, above the highest top or where an area has no banks
		float top = clear > 0.004 && height < 1.12 && shape.y > 0.01 ? bankTop(at.xz, shape.y, shape.w, mip) : 0.0;
		float depth = (top - height) / EDGE;
		if (i > 0 && max(depth, depthBefore) > 0.0 && top + topBefore > 0.0) {
			float sunk = depth - depthBefore;
			if (depthBefore <= 0.0 || i == 1) {
				float enter = mix(before, now, depthBefore < 0.0 ? -depthBefore / sunk : 0.0);
				light = bankColor(camera.xyz + path * enter, shape, log2(0.0025 * reach * enter + 1.0));
			}
			float inside = abs(sunk) > 0.01 ? (filled(depth) - filled(depthBefore)) / sunk : clamp(depth, 0.0, 1.0);
			// The last banks of an area get thinner, so that they can come and go
			float thick = sun.w * min(shape.y / 0.12, 1.0) * inside * smoothstep(0.0, 0.2, max(top, topBefore)) * torn(at.xz, shape.x - at.y, mip) * clear;
			float passed = exp(-reach * (now - before) * thick);
			fog.rgb += light * fog.a * (1.0 - passed);
			fog.a *= passed;
			if (fog.a < 0.02)
				break;
		}
		before = now;
		topBefore = top;
		depthBefore = depth;
	}
	return fog;
}

// The haze and the tall, soft mist. rgb: their light, a: the part of the world that still shows through
vec4 fogAlong(vec3 path, vec3 air) {
	float reach = length(path);
	vec4 fog = vec4(0.0, 0.0, 0.0, 1.0);
	float before = 0.0, above = 0.0, zoom = distance(camera.xyz, vec3(player.x, camera.w, player.y));
	for (int i = 1; i <= STEPS; i++) {
		// Shorter towards the ground, where the most mist is
		float rest = 1.0 - float(i) / float(STEPS), now = 1.0 - rest * rest;
		vec3 middle = camera.xyz + path * 0.5 * (before + now);
		float part = now - before;
		float size = reach * part;
		before = now;

		vec2 uv = placeOf(middle.xz);
		vec4 shape = textureLod(places, vec3(uv, 1.0), 0.0);
		above = shape.x - middle.y;
		float clear = clearing(middle.xz);
		if (clear * part < 0.0001)
			continue;
		vec4 place = textureLod(places, vec3(uv, 0.0), 0.0);
		float climb = max(0.5 * abs(path.y) * part, 1.0);

		// Haze runs from a deep color, like the blue of mountains, to the color of the sky right behind it. So the two always
		// agree, and it never outshines the sky. The air up to the player is clean, or it would look like smoke.
		float beyond = max(reach * (now - 0.5 * part) - zoom, 0.0);
		float haze = drift2.w * shape.z * exp(-max(above, 0.0) / 3000.0) * min(beyond / 2560.0, 1.5);
		vec3 light = mix(near.rgb, air, smoothstep(0.0, 5120.0, beyond)) * haze;

		float mist = drift2.z * place.a * (column((above + climb) / TOP) - column((above - climb) / TOP)) * TOP / (2.0 * climb);
		light += mix(place.rgb, air, 0.15) * (0.7 + 0.7 * clamp(above / TOP, 0.0, 1.0)) * mist;

		float thick = haze + mist;
		float passed = exp(-size * clear * thick);
		fog.rgb += light / max(thick, 1e-9) * fog.a * (1.0 - passed);
		fog.a *= passed;
	}
	// Light falls through gaps in the clouds onto the mist, so follow it up from there to its gap
	if (right.w > 0.0) {
		vec3 spot = camera.xyz + 0.8 * path;
		vec2 gap = spot.xz - spot.y * TO_SUN.xz / TO_SUN.y;
		float open = 2.0 * textureLod(noise, gap / 8192.0 + drift.xy, log2(reach / 512.0 + 1.0)).r;
		fog.rgb *= 1.0 + 0.25 * right.w * sun.rgb * (open - 1.0) * clamp(1.0 - above / TOP, 0.0, 1.0);
	}
	return fog;
}

// What lies behind the world. It never looks at the map: the only mist in front of it is that of the area around
// the player, the same on all sides. If the game has a sky of its own, that one stays.
vec3 skyBehind(vec3 own, float rise, float sunward, float glow) {
	vec3 behind = own;
	if (up.w < 0.5) {
		float sunward4 = sunward * sunward * sunward * sunward;
		behind = mix(mix(sky.rgb, sun.rgb, 0.7 * glow), top.rgb, smoothstep(0.0, 0.28, rise));
		behind *= 1.0 + sun.rgb * right.w * (0.3 * sunward4 * sunward4 + smoothstep(0.9995, 0.9998, sunward));
	}
	float over = (1.0 / 3.0 - column((camera.w - camera.y) / TOP)) * TOP / max(rise, 0.04);
	return mix(mix(mix(far.rgb, sky.rgb, 0.15), sun.rgb, glow), behind, exp(-far.w * over));
}

void main() {
	ivec2 pixel = ivec2(vec2(textureSize(depths, 0)) * (screen * 0.5 + 0.5));
	vec3 color = toLinear(texelFetch(picture, pixel, 0).rgb);

	// The GPU plugin stores 100 / distance, and 0 where there is no world
	float stored = texelFetch(depths, pixel, 0).r;
	stored = forward.w > 0.5 ? stored : stored * 2.0 - 1.0;
	bool world = stored > 0.0;

	vec3 ray = forward.xyz + screen.x * right.xyz + screen.y * up.xyz;
	vec3 direction = normalize(ray);
	float sunward = max(dot(direction, TO_SUN), 0.0);
	float glow = 0.5 * right.w * sunward * sunward * sunward * sunward * sunward * sunward;
	float rise = mix(max(-direction.y, 0.0), abs(direction.y), top.w);

	if (world) {
		float surface = 100.0 / stored;
		vec3 path = ray * surface;
		vec3 spot = camera.xyz + path;

		// The loaded world ends somewhere, so let it dissolve into the sky
		vec2 inside = min(spot.xz - edges.xy, edges.zw - spot.xz);
		float solid = smoothstep(0.0, sky.w, min(inside.x, inside.y));
		// Underground light does not reach that far
		solid *= 1.0 - top.w * smoothstep(lit.x, lit.y, distance(spot.xz, player.xy));
		// Inside the clear area the way from the camera is clear too, so the game stays exactly as it is
		if (solid == 1.0 && clearing(spot.xz) < 0.004)
			discard;

		// The banks lie on the ground, so all of the mist and haze is in front of them. However thick they get,
		// a part of the world always shows through. That keeps them mist, and what is behind them readable.
		vec4 low = banksAlong(path);
		color = mix(color, color * low.a + low.rgb, 0.72);
		vec4 fog = fogAlong(path, mix(sky.rgb, sun.rgb, 0.7 * glow));
		// A veil in one color turns everything gray. So it takes on some of the color behind it, as bright as it was before.
		// The thicker it gets, the less, because far away everything ends in the sky.
		float bright = brightness(fog.rgb);
		fog.rgb *= mix(vec3(1.0), min(color / max(brightness(color), 1e-4), 1.8), 0.6 * smoothstep(0.0, 0.6, fog.a));
		fog.rgb *= bright / max(brightness(fog.rgb), 1e-6);
		// Air takes away blue first, so what shows through turns warmer with the distance
		color = color * pow(vec3(fog.a), vec3(0.75, 0.9, 1.3)) + fog.rgb;
		// Between the color of a thing and that of the air lies a muted one. Those get richer, strong ones stay as they are.
		float muted = min(color.r, min(color.g, color.b)) / max(max(color.r, max(color.g, color.b)), 1e-4);
		color = deeper(color, 4.0 * fog.a * (1.0 - fog.a) * smoothstep(0.35, 0.65, muted) * (1.0 - top.w));

		if (solid < 1.0)
			color = mix(skyBehind(sky.rgb, rise, sunward, glow), color, solid);
	} else {
		color = skyBehind(color, rise, sunward, glow);
	}

	// A trace of noise hides the steps between nearly equal colors
	result = vec4(toScreen(color) + (grain() - 0.5) / 255.0, 1.0);
}
