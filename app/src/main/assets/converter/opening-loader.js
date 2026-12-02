// Both the settings gallery and the offline player read the same published map list.
(async () => {
  const response = await fetch("maps.json");
  if (!response.ok) throw new Error("maps.json " + response.status);
  window.openingMaps = await response.json();
  const player = document.createElement("script");
  player.src = "opening.js";
  document.body.append(player);
})().catch(() => {
  document.querySelector("#status").textContent = "开屏地图载入失败";
  if (new URLSearchParams(location.search).get("native") === "1") location.assign("/enter/point");
});
