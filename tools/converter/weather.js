import profiles from "./environments.json";

// The renderer consumes an already chosen pair. The same seven entries drive
// surface materials, sky, precipitation and the standalone review controls.
export const environments=Object.freeze(profiles.map(Object.freeze));
export function environmentFor(weather,timeOfDay) {
  return environments.find(e=>e.weather===weather && e.timeOfDay===timeOfDay);
}
export function lowQuality() {
  const value = new URLSearchParams(location.search).get("quality") || window.INFOSET_GIFT?.quality;
  if (value) return value === "low";
  return (navigator.deviceMemory || 8) <= 4 || (navigator.hardwareConcurrency || 8) <= 4;
}

