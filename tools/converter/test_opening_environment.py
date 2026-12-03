"""Run with Python and Playwright Chromium. CHROMIUM_PATH selects a system browser."""
import json
import os
from contextlib import contextmanager
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread

import unittest
from playwright.sync_api import sync_playwright

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets/converter"
PAIRS = [("clear", "day"), ("clear", "dusk"), ("after_rain", "day"), ("downpour", "night"),
         ("snow", "day"), ("snow", "dusk"), ("snow", "night")]


@contextmanager
def host():
    server = ThreadingHTTPServer(("127.0.0.1", 0), partial(SimpleHTTPRequestHandler, directory=str(ASSETS)))
    thread = Thread(target=server.serve_forever, daemon=True)
    thread.start()
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=os.environ.get("CHROMIUM_PATH"),
            args=["--no-sandbox", "--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader"])
        yield browser, f"http://127.0.0.1:{server.server_port}/index.html"
        browser.close()
    server.shutdown()
    server.server_close()
    thread.join()


class OpeningPreviewTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.session = host()
        cls.host = cls.session.__enter__()
        cls.addClassCleanup(cls.session.__exit__, None, None, None)

    def test_native_scene_receives_every_pair(self):
        browser, url = self.host
        page = browser.new_page(viewport={"width": 360, "height": 600})
        # Observe the state returned by the shipped renderer, including its model and the absence of legacy overlays.
        page.route("**/opening.js", lambda route: route.fulfill(content_type="application/javascript", body="""
          const originalLoad = ConverterWorld.load;
          ConverterWorld.load = async (...args) => {
            const st = await originalLoad(...args);
            window.received = [st.place, st.weather, st.timeOfDay, Object.hasOwn(st, "trace"), Object.hasOwn(st, "paper")];
            document.documentElement.dataset.sceneReady = "yes";
            return st;
          };
        """ + (ASSETS / "opening.js").read_text()))
        try:
            for weather, time in PAIRS:
                page.goto(f"{url}?native=1&scene=lodge&weather={weather}&timeOfDay={time}&trace=notes&reduce=1")
                page.locator("html[data-scene-ready=yes]").wait_for(state="attached")
                assert page.evaluate("received") == ["villa", weather, time, False, False]
        finally:
            page.close()


    def test_new_map_limits_manual_and_random_choices(self):
        browser, url = self.host
        page = browser.new_page()
        maps = json.loads((ASSETS / "maps.json").read_text())
        maps["lodge"] = {"name": "测试地图", "environments": [["snow", "dusk"]]}
        page.route("**/maps.json", lambda route: route.fulfill(json=maps))
        try:
            page.goto(url + "?scene=villa#studio")
            page.locator("select[name=scene]").select_option("lodge")
            assert page.locator("select[name=weather] option").all_text_contents() == ["大雪"]
            assert page.locator("select[name=timeOfDay] option").all_text_contents() == ["黄昏"]
            page.get_by_text("随机天气与时段").click()
            page.get_by_text("观看组合").click()
            assert page.evaluate("InfoSETGift.current") == {"scene": "lodge", "weather": "snow", "timeOfDay": "dusk"}
        finally:
            page.close()

    def test_preview_pickers_random_and_legacy_inputs(self):
        browser, url = self.host
        page = browser.new_page()
        try:
            page.goto(url + "#studio")
            assert page.locator("select[name=scene] option").all_text_contents() == ["泳池别墅"]
            weather = page.locator("select[name=weather]")
            time = page.locator("select[name=timeOfDay]")
            assert weather.locator("option").count() == 4
            assert time.locator("option").count() == 3
            assert page.locator("select[name=trace]").count() == 0
            assert "trace" not in page.evaluate("InfoSETGift.current")
            weather.select_option("downpour")
            assert time.input_value() == "night"
            time.select_option("dusk")
            assert weather.input_value() == "clear"
            weather.select_option("after_rain")
            assert time.input_value() == "day"
            for index, (w, t) in enumerate(PAIRS):
                page.evaluate("v => Math.random = () => v", (index + 0.5) / len(PAIRS))
                page.get_by_text("随机天气与时段").click()
                assert (weather.input_value(), time.input_value()) == (w, t)
                assert page.locator("output").inner_text().count("=") == 3
                assert page.evaluate("() => { const c=InfoSETGift.choose(); return [c.weather, c.timeOfDay]; }") == [w, t]
            page.get_by_text("观看组合").click()
            assert page.evaluate("InfoSETGift.current.timeOfDay") == "night"
            for old in ("sunbreak", "sunshower", "thunder", "dawn", "dusk", "gale", "snowdawn", "snownight"):
                result = page.evaluate("w => { InfoSETGift.open({weather:w}); return InfoSETGift.current; }", old)
                assert (result["weather"], result["timeOfDay"]) in PAIRS
        finally:
            page.close()


if __name__ == "__main__":
    unittest.main()
