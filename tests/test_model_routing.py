"""Tes FUNGSI ROUTING ASLI: Manual 100%, Auto kualitas, label model jujur."""

from tests.support import IsolatedTest
from engine import provider_config as pc
from engine import task_router as tr


def make_cfg(active_provider="auto", active_model="smart-auto", providers=None):
    cfg = pc.default_config()
    cfg["active_provider"] = active_provider
    cfg["active_model"] = active_model
    keys = {pid: "" for pid in pc.PROVIDER_IDS}
    for pid in (providers if providers is not None else pc.PROVIDER_IDS):
        keys[pid] = "test-key"
    cfg["keys"] = keys
    cfg["cloudflare_account_id"] = "test-account"
    cfg["custom"] = {
        "base_url": "http://127.0.0.1:1234/v1",
        "api_key": "test-key",
        "model_id": "custom-model",
        "multimodal": False,
    }
    return cfg


class ManualModeTest(IsolatedTest):
    def test_manual_memakai_provider_dan_model_persis(self):
        cfg = make_cfg("groq", "llama-3.1-8b-instant")
        profile = tr.classify_task("riset mendalam struktur bab", [])
        route = tr.resolve_route(cfg, profile, pc.catalog(cfg))
        self.assertEqual(route["status"], "ok")
        self.assertEqual(route["mode"], "manual")
        self.assertEqual(route["provider"], "groq")
        self.assertEqual(route["model"], "llama-3.1-8b-instant")
        self.assertEqual(route["fallback_chain"], [])
        self.assertFalse(route["overrode_manual"])

    def test_manual_tanpa_key_error_jujur_tanpa_fallback(self):
        cfg = make_cfg("cohere", "command-r", providers=["gemini"])
        profile = tr.classify_task("buat video", [])
        route = tr.resolve_route(cfg, profile, pc.catalog(cfg))
        self.assertEqual(route["status"], "error")
        self.assertEqual(route["mode"], "manual")
        self.assertFalse(route["overrode_manual"])
        self.assertEqual(route["fallback_chain"], [])
        self.assertIn("Manual", route["message"])

    def test_manual_tidak_ditimpa_walau_kuota_habis(self):
        cfg = make_cfg("zai", "glm-4.7-flash")

        class Exhausted:
            def is_available(self, provider):
                return False

        profile = tr.classify_task("buat video marketing", [])
        route = tr.resolve_route(cfg, profile, pc.catalog(cfg), Exhausted())
        self.assertEqual(route["status"], "ok")
        self.assertEqual(route["provider"], "zai")
        self.assertEqual(route["fallback_chain"], [])


class AutoQualityTest(IsolatedTest):
    def test_auto_memilih_kualitas_bukan_latensi(self):
        # groq hanya punya model ultra-cepat tanpa reasoning; nvidia punya reasoning.
        cfg = make_cfg("auto", "smart-auto", providers=["groq", "nvidia"])
        profile = tr.classify_task(
            "riset mendalam: struktur bab, hook, angle, analisis kompetitor", []
        )
        route = tr.resolve_route(cfg, profile, pc.catalog(cfg))
        self.assertEqual(route["status"], "ok")
        self.assertEqual(route["mode"], "auto")
        self.assertEqual(route["provider"], "nvidia")
        self.assertTrue(route["capabilities"].get("reasoning"))
        self.assertGreater(route["quality_score"], 0)
        self.assertIn("bukan latensi", route["selection_reason"])

    def test_auto_menghormati_kunci_multimodal(self):
        cfg = make_cfg("auto", "smart-auto", providers=pc.PROVIDER_IDS)
        profile = tr.classify_task("analisis visual gambar ini", ["/tmp/foto.jpg"])
        self.assertTrue(profile["requires_multimodal"])
        route = tr.resolve_route(cfg, profile, pc.catalog(cfg))
        self.assertEqual(route["status"], "ok")
        self.assertTrue(route["capabilities"].get("multimodal"))

    def test_semua_provider_gratis_tetap_bisa_dirutekan(self):
        cfg = make_cfg("auto", "smart-auto", providers=pc.PROVIDER_IDS)
        catalog = pc.catalog(cfg)
        for provider in catalog["providers"]:
            self.assertTrue(provider["configured"], provider["id"])
            self.assertTrue(any(m.get("free") for m in provider["models"]), provider["id"])

        prompts = {
            "multimodal_visual": ("analisis visual gambar ini", ["/tmp/a.jpg"]),
            "deep_creative": ("riset mendalam struktur bab long-form", []),
            "pipeline_execution": ("buat proyek dan render video", []),
            "complex_agent": ("debug traceback dan perbaiki bug arsitektur", []),
            "fast_chat": ("halo apa kabar", []),
        }
        for expected_task, (prompt, files) in prompts.items():
            profile = tr.classify_task(prompt, files)
            route = tr.resolve_route(cfg, profile, catalog)
            self.assertEqual(route["status"], "ok", expected_task)
            self.assertIsNotNone(route["provider"], expected_task)
            self.assertIsNotNone(route["model"], expected_task)


class HonestLabelTest(IsolatedTest):
    def test_tanpa_provider_label_jujur(self):
        label = tr.honest_model_label(None, None)
        self.assertEqual(label["label"], "Belum ada model aktif")
        self.assertTrue(label["honest"])

    def test_fallback_ditandai_di_label(self):
        label = tr.honest_model_label("gemini", "gemini-2.5-flash", "auto", "", fallback_from="groq")
        self.assertTrue(label["is_fallback"])
        self.assertIn("fallback dari groq", label["label"])

    def test_ketidakcocokan_manual_ditandai(self):
        label = tr.honest_model_label("groq", "llama-3.1-8b-instant", "gemini", "gemini-2.5-pro")
        self.assertTrue(label["mismatch"])
        self.assertIn("bukan gemini", label["label"])

    def test_label_normal_menyebut_model_nyata(self):
        label = tr.honest_model_label("groq", "llama-3.3-70b-versatile", "auto", "")
        self.assertEqual(label["label"], "groq/llama-3.3-70b-versatile")
        self.assertFalse(label["mismatch"])
