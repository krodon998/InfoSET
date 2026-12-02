// wind, wetness, precipitation, snow cover, artificial light and fog density.
const conditions = {
  sunbreak:  [.37, .72, .06, 0, .25, .022],
  sunshower: [.48, .68, .40, 0, .20, .018],
  downpour:  [.91, 1,   1,   0, .94, .048],
  thunder:   [1.12, 1,  .96, 0, 1,   .055],
  dawn:      [.21, .32, 0,   0, .36, .038],
  dusk:      [.31, .17, 0,   0, .85, .023],
  gale:      [1.6, .27, 0,   0, .55, .036],
  snowdawn:  [.55, .16, 0, .72, .44, .032],
  snownight: [.44, .12, 0,   1, 1,   .046],
};
export function conditionsFor(id) {
  const [wind, wet, rain, snow, lamps, fog] = conditions[id];
  return {wind, wet, rain, snow, lamps, fog};
}
export function lowQuality() {
  const value = new URLSearchParams(location.search).get("quality") || window.INFOSET_GIFT?.quality;
  if (value) return value === "low";
  return (navigator.deviceMemory || 8) <= 4 || (navigator.hardwareConcurrency || 8) <= 4;
}

