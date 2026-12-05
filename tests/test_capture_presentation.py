import unittest
from scripts.capture_presentation import candidates, select_layer, latency, MAX_TIME, wait_for_presentation


class PresentationDiagnosticTest(unittest.TestCase):
    def test_only_owned_fixture_surface(self):
        good = "SurfaceView[com.androidmocks.app/.FixtureActivity]#12"
        self.assertEqual(candidates(good + "\nSurfaceView[other.com.androidmocks.app/.FixtureActivity]#13\nSurfaceView[com.androidmocks.app/.MainActivity]#1"), [good])

    def test_ambiguous_candidates_retained(self):
        a = "SurfaceView[com.androidmocks.app/.FixtureActivity]#1"
        b = a[:-1] + "2"
        self.assertEqual(candidates(a+"\n"+b), [a,b])

    def test_pending_and_zero_not_presentation(self):
        result = latency(f"16666667\n0 0 0\n100 {MAX_TIME} 120\n100 140 120\n")
        self.assertEqual(result["pending_rows"], 1)
        self.assertEqual(result["zero_rows"], 1)
        self.assertEqual(result["rows"][0]["actual_minus_ready_ns"], 20)

    def test_no_valid_frame(self):
        for raw in ("", "0\n", "16666667\n0 0 0\n", "16666667\npermission denied"):
            with self.subTest(raw=raw):
                self.assertEqual(latency(raw)["status"], "unavailable")

    def test_actual_api26_background_not_buffer(self):
        name = "SurfaceView - com.androidmocks.app/com.androidmocks.app.FixtureActivity#0"
        layers = candidates("Background for - " + name + "\n" + name)
        self.assertEqual(select_layer(layers), {"name": name, "kind": "legacy_surface"})

    def test_actual_api36_blast_child_and_parent(self):
        base = "f186e3b SurfaceView[com.androidmocks.app/com.androidmocks.app.FixtureActivity]"
        lines = [
            "RequestedLayerState{Background for " + base + "#156 parentId=154 relativeParentId=150 z=-2147483648}",
            "RequestedLayerState{" + base + "#154 parentId=153 relativeParentId=150 z=-2}",
            "RequestedLayerState{" + base + "(BLAST)#155 parentId=154}",
        ]
        self.assertEqual(select_layer(candidates("\n".join(lines))),
                         {"name": base + "(BLAST)#155", "kind": "blast_child", "parent_id": 154})
        wrong = lines[:2] + [lines[2].replace("parentId=154", "parentId=999")]
        self.assertIsNone(select_layer(candidates("\n".join(wrong))))
        self.assertIsNone(select_layer(candidates("\n".join(lines + [lines[2].replace("#155", "#157")]))))

    def test_rejects_other_package_and_unknown_layout(self):
        self.assertEqual(candidates("SurfaceView[com.androidmocks.app.fake/.FixtureActivity]#1"), [])
        self.assertIsNone(select_layer(["SurfaceView[com.androidmocks.app/.FixtureActivity]#12"]))
        self.assertIsNone(select_layer(["Background for - SurfaceView - com.androidmocks.app/.FixtureActivity#0"]))

    def test_wait_requires_new_layer_evidence_and_valid_row(self):
        ticks=[0.0]
        def clock(): return ticks[0]
        def pause(t): ticks[0]+=t
        layer={"name":"fixture","kind":"legacy_surface"}
        results=iter([{"status":"unavailable","selected_layer":layer},
                      {"status":"observed","selected_layer":layer,"rows":[{"actual_ns":12,"ready_ns":11}]}])
        wait=wait_for_presentation("emulator-5554",{"status":"absent","serial":"emulator-5554"},
                                   lambda s,d: next(results),clock,pause)
        self.assertEqual(wait["status"],"observed")
        self.assertEqual(len(wait["observations"]),2)
        self.assertEqual(wait_for_presentation("emulator-5554",{"status":"unavailable"})["reason"],"no_proven_pre_entry_absence")

    def test_wait_rejects_layer_change_and_is_bounded(self):
        ticks=[0.0]
        def clock(): return ticks[0]
        def pause(t): ticks[0]+=t
        baseline={"status":"absent","serial":"emulator-5554"}
        results=iter([{"status":"unavailable","selected_layer":{"name":"a"}},
                      {"status":"observed","selected_layer":{"name":"b"},"rows":[{"actual_ns":12,"ready_ns":11}]}])
        self.assertEqual(wait_for_presentation("emulator-5554",baseline,lambda s,d:next(results),clock,pause)["reason"],"layer_changed")
        result=wait_for_presentation("emulator-5554",baseline,lambda s,d:{"status":"unavailable"},clock,pause)
        self.assertEqual(result["status"],"unavailable")
        self.assertLessEqual(len(result["observations"]),25)
