import hashlib
import json
import re
import struct
import subprocess
import sys
import tempfile
import zlib
import unittest
from pathlib import Path

from scripts.studio_push_instrumentation import (
    GALLERY_RETRY_COMPLETED, GALLERY_RETRY_IMAGES, PREFIX, SUITES, verify_compact_still_journey,
    verify_gallery_process_death, verify_gallery_retry_proof, verify_instrumentation, verify_recording_journey,
    verify_split_screen_share,
)


def bundle(cls, test, code, count):
    return (
        f"INSTRUMENTATION_STATUS: numtests={count}\n"
        f"INSTRUMENTATION_STATUS: test={test}\n"
        f"INSTRUMENTATION_STATUS: class={cls}\n"
        f"INSTRUMENTATION_STATUS_CODE: {code}\n"
    )


def record(expected):
    tests = [(PREFIX + cls, test) for cls, methods in expected.items() for test in methods]
    n = len(tests)
    return "".join(bundle(cls, test, code, n) for cls, test in tests for code in (1, 0)) + (
        f"OK ({n} {'test' if n == 1 else 'tests'})\nINSTRUMENTATION_CODE: -1\n"
    )


class StudioPushInstrumentationTest(unittest.TestCase):
    def test_suite_lists_match_real_instrumentation_methods_and_access_constraints(self):
        for expected in SUITES.values():
            for cls, methods in expected.items():
                source = Path(f"app/src/androidTest/java/com/androidmocks/app/{cls}.kt").read_text()
                self.assertEqual(set(methods), set(re.findall(r"@Test\s+fun\s+(\w+)\(", source)))
                self.assertNotRegex(source, r"@Ignore\b")
                if cls == "GalleryStillProcessDeathTest":
                    self.assertIn('GalleryProcessFixture.requireHostPhase("relaunch")', source)
                else:
                    self.assertNotRegex(source, r"assume(?:True|False)\(")
                if cls not in {"GalleryStillCommitTest", "GalleryStillProcessDeathTest"}:
                    self.assertNotIn("@SdkSuppress", source)

    def test_accepts_exact_completed_suites_with_crlf(self):
        for name, expected in SUITES.items():
            with self.subTest(suite=name):
                self.assertEqual(sum(map(len, expected.values())),
                                 len(verify_instrumentation(record(expected).replace("\n", "\r\n"), expected)))

    def test_full_release_uses_current_cases_not_seven_test_banner(self):
        shell = Path("scripts/bounded_emulator_smoke.sh").read_text()
        product_block = shell.split("studio_rc=0", 1)[1].split('mkdir -p "$out/studio-visual"', 1)[0]
        self.assertIn('scripts.studio_push_instrumentation studio "$out/studio-instrumentation.txt"', product_block)
        self.assertIn('[[ "$studio_rc" != 0 ]]', product_block)
        self.assertNotIn("7 tests", product_block)
        all_cases = SUITES["studio"]
        studio = all_cases["StudioIntegrationTest"]
        before_custom_timing = tuple(case for case in studio
                                     if case != "customMotionCurveSurvivesDurableSaveForkAndNativeRestore")
        before_pending_recovery = tuple(case for case in before_custom_timing
                                        if case != "recoveryCopyConfirmedBeforeRotationStaysReviewableWhileItsWriteIsPending")
        before_renderer_retry = tuple(case for case in before_pending_recovery
                                      if case != "stalledRendererRetryKeepsTheExactPausedProjectAndScreen")
        before_recovery_handoff = tuple(case for case in before_renderer_retry
                                        if case != "explicitRecoveryCopyOpensFromTheRealReceiptWithoutSavingTheBlockedSource")
        before_unsaved_recovery = tuple(case for case in before_recovery_handoff
                                        if case != "visibleMotionEditSurvivesRecreateWhenAutosaveFailsAndRetriesItsExactBytes")
        before_animated_rejection = tuple(case for case in before_unsaved_recovery
                                          if case != "animatedScreenSelectionPreservesAuthoredSceneAndAllowsAnExplicitStaticRetry")
        before_screen_recovery = tuple(case for case in before_animated_rejection
                                       if case != "undoRemoveScreenRestoresExactImageWithoutRevertingTheSceneOrFollowingTheProjectSwitch")
        before_trim_recovery = tuple(case for case in before_screen_recovery
                                     if case != "motionTrimCancelUndoAndRedoKeepTheReviewedStillAndOriginalInPoint")
        before_look_review = tuple(case for case in before_trim_recovery
                                   if case != "pausedMotionLookEditsAndHistoryKeepTheExactExportedPose")
        before_stale_controls = tuple(case for case in before_look_review
                                      if case != "delayedPoseControlsCannotRetimeOrDeleteAnotherRenderedRevision")
        prior_selection_gate = tuple(case for case in before_stale_controls
                                     if case != "selectingMotionCameraRestoresTheExportedPoseAndEditTargetThroughUndoRedo")
        previous = tuple(case for case in prior_selection_gate if case != "duplicateSameAngleUndoKeepsTimingOnTheOriginalPose")
        prior_device_gate = tuple(case for case in previous
                                  if case != "switchingMockupKeepsTheSelectedMotionAngleThroughUndoAndRedo")
        self.assertEqual(11, len(prior_device_gate))
        self.assertEqual(12, len(previous))
        self.assertEqual(13, len(prior_selection_gate))
        self.assertEqual(14, len(before_stale_controls))
        self.assertEqual(15, len(before_look_review))
        self.assertEqual(16, len(before_trim_recovery))
        self.assertEqual(17, len(before_screen_recovery))
        self.assertEqual(18, len(before_animated_rejection))
        self.assertEqual(19, len(before_unsaved_recovery))
        self.assertEqual(20, len(before_recovery_handoff))
        self.assertEqual(21, len(before_renderer_retry))
        self.assertEqual(22, len(before_pending_recovery))
        self.assertEqual(23, len(before_custom_timing))
        self.assertEqual(24, len(verify_instrumentation(record(all_cases), all_cases)))
        for old in (studio[:7], prior_device_gate, previous, prior_selection_gate,
                    before_stale_controls, before_look_review, before_trim_recovery, before_screen_recovery,
                    before_animated_rejection, before_unsaved_recovery, before_recovery_handoff, before_renderer_retry,
                    before_pending_recovery, before_custom_timing):
            with self.assertRaises(ValueError):
                verify_instrumentation(record({"StudioIntegrationTest": old}), all_cases)

    def test_two_device_proof_is_branch_scoped_and_cannot_pass_one_case(self):
        expected = SUITES["two-device-stage"]
        self.assertEqual(4, sum(map(len, expected.values())))
        self.assertEqual(4, len(verify_instrumentation(record(expected), expected)))
        removed_trio = {**expected, "FixedStageNativeTest": expected["FixedStageNativeTest"][:1]}
        with self.assertRaises(ValueError):
            verify_instrumentation(record(removed_trio), expected)
        for key in expected:
            with self.assertRaises(ValueError):
                verify_instrumentation(record({key: expected[key]}), expected)
        workflows = Path(".github/workflows")
        fast = (workflows / "studio-fast.yml").read_text()
        native = (workflows / "android.yml").read_text()
        branch = "refs/heads/feat/posekit-two-device"
        fast_push = next(line for line in fast.splitlines() if "branches:" in line)
        self.assertIn("branches: [feat/studio-integration, feat/studio-s4-validation, feat/posekit-two-device, feat/posekit-stage-looks, feat/stage-cinema-panorama, feat/cinema-hard-cut-tiled-stills, feat/cinema-light-direction]", fast_push)
        self.assertIn(branch, fast.split("candidate-native:", 1)[1])
        mode = next(line for line in native.splitlines() if "MOCKS_EMULATOR_SUITE:" in line)
        self.assertIn(branch, mode)
        stack = "refs/heads/feat/posekit-stage-looks"
        self.assertIn(stack, fast.split("candidate-native:", 1)[1])
        self.assertIn(stack, mode)
        self.assertIn(stack + "|", native)
        cinema = "refs/heads/feat/stage-cinema-panorama"
        self.assertIn(cinema, fast.split("candidate-native:", 1)[1])
        tiled = "refs/heads/feat/cinema-hard-cut-tiled-stills"
        candidate = fast.split("candidate-native:", 1)[1]
        self.assertIn("github.ref == '" + tiled + "'", candidate)
        self.assertIn("github.ref == '" + cinema + "' || github.ref == '" + tiled + "' || github.ref == 'refs/heads/feat/cinema-light-direction') && 'two-device-proof'", mode)
        direction = "refs/heads/feat/cinema-light-direction"
        self.assertIn(cinema + "|" + tiled + "|" + direction + ") branch=", native)
        self.assertIn("github.ref == '" + direction + "'", candidate)
        self.assertNotIn(direction + "*", fast + native)
        # The named branch is not a prefix glob or a default route for unrelated pushes.
        self.assertNotIn(tiled + "*", fast + native)
        self.assertNotIn("github.ref == 'refs/heads/main'", mode)
        self.assertIn("studio-min-sdk", mode)
        shell = Path("scripts/studio_push_acceptance.sh").read_text()
        self.assertIn('if [[ "$mode" == two-device-proof ]]; then\n  run_suite two-device-stage', shell)

    def test_cinema_stage_requires_editing_optical_and_panorama_cases_after_stage(self):
        expected = SUITES["stage-cinema"]
        self.assertEqual(3, len(verify_instrumentation(record(expected), expected)))
        with self.assertRaises(ValueError):
            verify_instrumentation(record({"FixedStageCinemaTest": expected["FixedStageCinemaTest"][:1]}), expected)
        shell = Path("scripts/studio_push_acceptance.sh").read_text()
        self.assertIn("run_suite two-device-stage\n  run_suite stage-cinema", shell)

    def test_min_sdk_retains_supported_contracts_without_claiming_gated_apis(self):
        expected = SUITES["persistence-min-sdk"]
        self.assertEqual(21, sum(map(len, expected.values())))
        self.assertIn("earlyReturnedFilesGrantWaitsAndCannotPublishIntoAnotherStudio", expected["StillFilesRegistryTest"])
        self.assertIn("directShareWaitsForTopResumedAndRevokedCopyCannotLaunch", expected["StillFilesRegistryTest"])
        self.assertIn("stoppingStudioRetiresShareButKeepsExplicitFilesHandoff", expected["StillFilesRegistryTest"])
        self.assertIn("recreatedStudioBlocksFilesAndShareUntilTheBoundProjectActuallyLoads", expected["StillFilesRegistryTest"])
        self.assertEqual(
            {"GalleryStillCommitTest", "StillFilesProviderTest"},
            set(SUITES["persistence"]) - set(expected),
        )
        self.assertIn("actualVfrBFramesAndAnonymousFile", expected["RecordingFrameSourceTest"])
        self.assertNotIn("NativeMotionCandidateTest", expected)
        with self.assertRaises(ValueError):
            verify_instrumentation(record(SUITES["persistence"]), expected)

    def test_split_share_requires_two_real_tasks_no_replay_and_exact_fresh_bytes(self):
        good = {"studioTask": 8, "adjacentTask": 9, "studioBounds": [0, 20, 480, 620],
                "adjacentBounds": [0, 624, 480, 1200], "chooserCounts": [0, 0, 1],
                "bothResumedOnLoss": True, "inactiveCopyRemoved": True, "preSplitCopyRemoved": True, "sameProject": True,
                "abandonedSha256": "a" * 64, "expectedSha256": "b" * 64,
                "readbackSha256": "b" * 64, "bytes": 93}
        self.assertEqual(verify_split_screen_share(json.dumps(good)), good)
        for key, replacement in (
            ("adjacentTask", 8), ("bothResumedOnLoss", False), ("adjacentBounds", [0, 600, 480, 1200]),
            ("chooserCounts", [0, 1, 1]), ("chooserCounts", [False, 0, 1]),
            ("inactiveCopyRemoved", False), ("preSplitCopyRemoved", False), ("sameProject", False), ("readbackSha256", "a" * 64),
            ("abandonedSha256", "b" * 64), ("bytes", 4097)
        ):
            with self.subTest(key=key, replacement=replacement), self.assertRaises(ValueError):
                verify_split_screen_share(json.dumps(dict(good, **{key: replacement})))
        script = Path("scripts/studio_push_acceptance.sh").read_text()
        self.assertNotIn("run_split_screen_share", script.split("run_suite persistence-min-sdk", 1)[1].split("exit 0", 1)[0])
        self.assertIn('split-screen-share "$out/split-screen-share.log" --split-share "$proof"', script)
        self.assertIn("run_split_screen_share || failed=1", script)

    def test_native_files_fences_back_and_checks_the_completed_monitor(self):
        root = Path("app/src/androidTest/java/com/androidmocks/app")
        files = (root / "StillSystemFilesTest.kt").read_text()
        cancellation = files.split("fun cancelFromPicker", 1)[1].split("fun openPicker", 1)[0]
        self.assertIn("awaitSave(name)", cancellation)
        self.assertIn("cancelSurface(name)!=current", cancellation)
        self.assertIn("else if(!receipt.isDone)", cancellation)
        self.assertIn("keyboardBacks<3 else pickerBacks<3", cancellation)
        self.assertNotIn("stableSince", cancellation)
        self.assertIn("Activity.RESULT_CANCELED", files)
        gallery = (root / "GalleryStillCommitTest.kt").read_text()
        method = gallery.split("fun cancelledStudioFilesAttemptKeepsGalleryReviewWithoutRegrantingShare", 1)[1].split("@Test", 1)[0]
        self.assertLess(method.index("requestArrived.await"), method.index("instrumentation.waitForIdleSync()"))
        self.assertLess(method.index("instrumentation.waitForIdleSync()"), method.index("assertEquals(1,monitor.hits)"))

    def test_false_green_and_wrong_method_do_not_count(self):
        expected = SUITES["codec-probe"]
        good = record(expected)
        for variant in (good.replace("directSwapchainPreservesPresentationTimes", "otherMethod"),
                        good.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: -3"),
                        good.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: -4"),
                        good.replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0"),
                        good.replace("numtests=2", "numtests=1"),
                        good + "INSTRUMENTATION_ABORTED: crash\n",
                        good + "INSTRUMENTATION_CODE: -1\n",
                        "OK (2 tests)\nINSTRUMENTATION_CODE: -1\n"):
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                verify_instrumentation(variant, expected)

    def test_duplicate_reordered_or_unfinished_results_fail(self):
        expected = {"StudioIntegrationTest": ("test",)}
        cls = PREFIX + "StudioIntegrationTest"
        start, finish = (bundle(cls, "test", code, 1) for code in (1, 0))
        tail = "OK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        for variant in (start + start + finish + tail, finish + start + tail, start + tail,
                        start + finish + finish + tail,
                        start + finish + tail + "INSTRUMENTATION_STATUS: class=unfinished\n"):
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                verify_instrumentation(variant, expected)


class GalleryProcessDeathTest(unittest.TestCase):
    GOOD = ("stoppedPid=1044\nrestartedPid=2135\nwrongProjectNoCheck=true\npreviewOnlyAfterExplicitCheck=true\n"
            "bothProjectsExactVisibleBytes=true\noneSyntheticRowPerProject=true\nsyntheticRowsRemoved=true\n"
            "failedStudioEditRecoveredAsSeparateExactCopy=true\nnewFailedScreenKeptExactOwnedBytes=true\n"
            "damagedScreenLayoutRenderedWithoutOriginalImage=true\n")

    def images(self, directory: Path) -> tuple[str, dict]:
        exports = {}
        suffix = ""
        for kind, color in (("full", b"\x14\xef\x45\xff"), ("retry", b"\x14\xef\x45\xff"),
                            ("layout", b"\x48\x48\x48\xff")):
            def chunk(tag: bytes, data: bytes) -> bytes:
                return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))
            png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1080, 1440, 8, 6, 0, 0, 0))
                   + chunk(b"IDAT", zlib.compress((b"\x00" + color * 1080) * 1440)) + chunk(b"IEND", b""))
            (directory / f"recovered-gallery-{kind}.png").write_bytes(png)
            digest = hashlib.sha256(png).hexdigest()
            exports[kind] = {"width": 1080, "height": 1440, "sha256": digest, "bytes": len(png)}
            suffix += f"{kind}RecoveryGalleryPng=1080x1440:{digest}\n"
            if kind == "retry":
                suffix += "recoveredGalleryCancelPreservedFirst=true\n"
        return self.GOOD + suffix, exports

    def test_exact_killed_writer_and_fresh_ui_receipts_agree(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            receipt, exports = self.images(directory)
            self.assertEqual({"stoppedPid": 1044, "restartedPid": 2135, "actions": 2,
                              "sameProjectOnly": True, "projectsWithExactBytes": 2, "noDuplicate": True, "syntheticCleanup": True,
                              "failedStudioEditRecoveredAsSeparateExactCopy": True, "newFailedScreenKeptExactOwnedBytes": True,
                              "damagedScreenLayoutRenderedWithoutOriginalImage": True, "recoveredGalleryCancelPreservedFirst": True,
                              "recoveredGalleryExports": exports},
                             verify_gallery_process_death("1044\n", receipt, directory))

    def test_reject_same_process_wrong_writer_and_missing_user_or_cleanup_evidence(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            receipt, _ = self.images(directory)
            for stopped, result in [
                ("2136\n", receipt), ("1044", receipt), ("0\n", receipt),
                ("1044\n", receipt.replace("2135", "1044")),
                ("1044\n", receipt.replace("previewOnlyAfterExplicitCheck=true\n", "")),
                ("1044\n", receipt.replace("bothProjectsExactVisibleBytes=true", "exactVisibleBytes=true")),
                ("1044\n", receipt.replace("syntheticRowsRemoved=true", "syntheticRowsRemoved=false")),
                ("1044\n", receipt + "syntheticRowsRemoved=true\n"),
                ("1044\n", receipt.replace("failedStudioEditRecoveredAsSeparateExactCopy=true\n", "")),
                ("1044\n", receipt.replace("newFailedScreenKeptExactOwnedBytes=true\n", "")),
                ("1044\n", receipt.replace("damagedScreenLayoutRenderedWithoutOriginalImage=true\n", "")),
                ("1044\n", self.GOOD),
                ("1044\n", receipt.replace("recoveredGalleryCancelPreservedFirst=true\n", "")),
                ("1044\n", receipt.replace("1080x1440", "1440x1080")),
            ]:
                with self.subTest(stopped=stopped, result=result), self.assertRaises(ValueError):
                    verify_gallery_process_death(stopped, result, directory)

    def test_rejects_swapped_missing_or_altered_gallery_bytes(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            receipt, exports = self.images(directory)
            full = directory / "recovered-gallery-full.png"
            layout = directory / "recovered-gallery-layout.png"
            with self.assertRaisesRegex(ValueError, "exactly the full, retry, and layout"):
                extra = directory / "extra"
                extra.touch()
                verify_gallery_process_death("1044\n", receipt, directory)
            extra.unlink()
            full.write_bytes(layout.read_bytes())
            with self.assertRaisesRegex(ValueError, "full Gallery PNG differs"):
                verify_gallery_process_death("1044\n", receipt, directory)
            with self.assertRaisesRegex(ValueError, "cannot export identical"):
                duplicate = receipt.replace("fullRecoveryGalleryPng=1080x1440:"+exports["full"]["sha256"],
                                            "fullRecoveryGalleryPng=1080x1440:"+exports["layout"]["sha256"])
                verify_gallery_process_death("1044\n", duplicate, directory)
            layout.unlink()
            with self.assertRaises(ValueError):
                verify_gallery_process_death("1044\n", receipt, directory)

    def test_native_proof_requires_the_real_primary_volume_and_retry_artifact(self):
        source = Path("app/src/main/java/com/androidmocks/app/StillPng.kt").read_text()
        self.assertIn("getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)", source)
        self.assertNotIn("resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI", source)
        source = Path("scripts/studio_push_acceptance.sh").read_text()
        self.assertIn("recovered-gallery-full.png recovered-gallery-retry.png recovered-gallery-layout.png", source)

    def test_the_native_writer_includes_gallery_proof_and_cli_refuses_legacy_footer(self):
        guest = Path("app/src/androidTest/java/com/androidmocks/app/GalleryStillProcessDeathTest.kt").read_text()
        self.assertIn("recoveryGallery=FailedStudioProcessFixture.verify(context,touch)", guest)
        # Checking the receipt producer as well as the parser catches a producer
        # that collects the proof but never includes it in its host-facing file.
        write = guest.split("File(context.cacheDir,GalleryProcessFixture.VERIFIED).writeText(", 1)[1]
        self.assertRegex(write, r'(?s)damagedScreenLayoutRenderedWithoutOriginalImage=true\\n"\s*\+\s*recoveryGallery\)')
        shell = Path("scripts/studio_push_acceptance.sh").read_text()
        self.assertRegex(shell, r'(?m)^  verified="\$\(python3 -m scripts\.studio_push_instrumentation gallery-process-death')
        self.assertIn('printf \'%s\\n\' "$verified" | tee "$journey"', shell)

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            images = root / "gallery"
            images.mkdir()
            receipt, digests = self.images(images)
            stopped = root / "stopped.txt"
            restarted = root / "restarted.txt"
            stopped.write_text("1044\n")
            command = [sys.executable, "-m", "scripts.studio_push_instrumentation",
                       "gallery-process-death", "--gallery-process", str(stopped), str(restarted), str(images)]
            restarted.write_text(self.GOOD)
            failed = subprocess.run(command, capture_output=True, text=True, check=False)
            self.assertNotEqual(0, failed.returncode)
            self.assertFalse(failed.stdout)
            self.assertIn("missing exact Gallery recovery", failed.stderr)
            restarted.write_text(receipt)
            passed = subprocess.run(command, capture_output=True, text=True, check=True)
            self.assertEqual(digests, json.loads(passed.stdout)["recoveredGalleryExports"])
            self.assertTrue(json.loads(passed.stdout)["recoveredGalleryCancelPreservedFirst"])

    def test_min_sdk_does_not_execute_api29_media_store(self):
        source = Path("scripts/studio_push_acceptance.sh").read_text()
        narrow = source.split('  # Direct recording decode and native scoped Files', 1)[1].split('exit 0', 1)[0]
        self.assertNotIn("run_gallery_process_death", narrow)
        self.assertIn('run_gallery_process_death || failed=1', source)
        self.assertNotIn("GalleryStillProcessDeathTest", SUITES["persistence-min-sdk"])
        self.assertIn("-e gallery_process_death writer", source)
        self.assertIn("run_suite gallery-process-death -e gallery_process_death relaunch", source)
        writer = Path("app/src/androidTest/java/com/androidmocks/app/GalleryStillProcessWriter.kt").read_text()
        self.assertIn('GalleryProcessFixture.requireHostPhase("writer")', writer)
        expected = SUITES["gallery-process-death"]
        skipped = record(expected).replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: -4")
        with self.assertRaises(ValueError):
            verify_instrumentation(skipped, expected)


class GalleryRetryProofTest(unittest.TestCase):
    @staticmethod
    def png(color: bytes) -> bytes:
        def chunk(kind, value):
            return struct.pack(">I", len(value)) + kind + value + struct.pack(">I", zlib.crc32(kind + value))

        return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0)) + \
            chunk(b"IDAT", zlib.compress((b"\x00" + color * 2) * 2)) + chunk(b"IEND", b"")

    def setUp(self):
        folder = self.enterContext(tempfile.TemporaryDirectory())
        self.directory = Path(folder)
        self.original = self.png(b"\x30\x70\x84")
        self.retry = self.png(b"\x58\x9c\x39")
        for name in GALLERY_RETRY_IMAGES:
            (self.directory / name).write_bytes(self.original if name.startswith("first") else self.retry)
        (self.directory / "completed.txt").write_bytes(GALLERY_RETRY_COMPLETED)

    def test_computes_independent_exact_native_byte_digests(self):
        result = verify_gallery_retry_proof(self.directory)
        self.assertTrue(result["cancelledRowAbsent"])
        self.assertTrue(result["sameProjectOnly"])
        self.assertTrue(result["syntheticCleanup"])
        hashes = result["images"]
        self.assertEqual(hashlib.sha256(self.original).hexdigest(), hashes["first-after-cancel.png"]["sha256"])
        self.assertEqual(hashes["first-after-cancel.png"], hashes["first-after-retry.png"])
        self.assertEqual(hashlib.sha256(self.retry).hexdigest(), hashes["retry-visible.png"]["sha256"])
        self.assertNotEqual(hashes["first-after-retry.png"], hashes["retry-visible.png"])

    def test_rejects_replaced_lost_trailing_or_oversized_native_bytes(self):
        path = self.directory / "first-after-retry.png"
        for value in (self.retry, self.original[:-1], self.original + b"junk", b"a" * 4097):
            with self.subTest(value_bytes=len(value)), self.assertRaises(ValueError):
                path.write_bytes(value)
                verify_gallery_retry_proof(self.directory)
        path.unlink()
        with self.assertRaises(ValueError):
            verify_gallery_retry_proof(self.directory)

    def test_rejects_missing_cleanup_and_cross_project_proof(self):
        complete = self.directory / "completed.txt"
        for claim in (b"cancelledRowAbsent", b"previousOnlyForOriginalProject", b"fixtureRowsCleaned"):
            with self.subTest(claim=claim), self.assertRaises(ValueError):
                complete.write_bytes(GALLERY_RETRY_COMPLETED.replace(claim + b"=true", claim + b"=false"))
                verify_gallery_retry_proof(self.directory)

    def test_only_the_api29_plus_native_lane_collects_guest_proof_after_its_suite(self):
        source = Path("scripts/studio_push_acceptance.sh").read_text()
        min_sdk = source.split('  # Direct recording decode and native scoped Files', 1)[1].split('exit 0', 1)[0]
        self.assertNotIn("run_persistence_with_gallery_retry_proof", min_sdk)
        self.assertIn("run_persistence_with_gallery_retry_proof || failed=1", source)
        self.assertIn('persistence "$out/persistence.log" --gallery-retry-proof "$proof"', source)
        native = Path("app/src/androidTest/java/com/androidmocks/app/GalleryStillCommitTest.kt").read_text()
        method = native.split("fun cancellingAfterGalleryRecoveryDraftKeepsEarlierStillAndRetryVerifiable()", 1)[1].split("@Test", 1)[0]
        cleanup = "cleanupGalleryFixture(resolver,syntheticRows,folder,assertionFailure)"
        self.assertLess(method.index(cleanup), method.index('File(evidence,"completed.txt")'))
        self.assertTrue(all(name in method for name in GALLERY_RETRY_IMAGES))


class RecordingJourneyTest(unittest.TestCase):
    GOOD = (
        "realPickerOwnerVerified=true\nrecreatedStudio=true\nconfirmedSyntheticFrameAt80ms=true\n"
        "accessibleEntryWithoutScroll=true\nuserActions=4\n"
        "tapToPickerMs=217\nrecreateToPickerMs=1303\nselectToReviewMs=870\nuseToPersistMs=329\n"
    )

    def test_emits_exact_actions_and_observed_durations(self):
        result = verify_recording_journey(self.GOOD)
        self.assertEqual(4, result["guestActions"])
        self.assertFalse(result["scrolledToEntry"])
        self.assertEqual(80, result["confirmedFrameMs"])
        self.assertEqual({
            "tapToPickerMs": 217, "recreateToPickerMs": 1303,
            "selectToReviewMs": 870, "useToPersistMs": 329,
        }, result["observedMs"])

    def test_recipe_needs_verified_app_entry_recovery_and_all_durations(self):
        for variant in (
            self.GOOD.replace("accessibleEntryWithoutScroll=true\n", ""),
            self.GOOD.replace("recreatedStudio=true", "recreatedStudio=false"),
            self.GOOD.replace("userActions=4", "userActions=3"),
            self.GOOD.replace("tapToPickerMs=217", "tapToPickerMs=-2"),
            self.GOOD.replace("recreateToPickerMs=1303", "recreateToPickerMs=120001"),
            self.GOOD.replace("selectToReviewMs=870", "useToPersistMs=870"),
            self.GOOD + "tapToPickerMs=217\n",
            self.GOOD.rstrip("\n"),
        ):
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                verify_recording_journey(variant)


class CompactStillJourneyTest(unittest.TestCase):
    GOOD = (
        "motionExportUserActions=5\ncompactNoScroll=true\nexactVisiblePlayheadPng=true\n"
        "originalSceneUnchanged=true\nsyntheticImageRemoved=true\nexactGalleryReviewUserActions=1\n"
        "compactInput=foreground-tagged-touch\ncompactMinimumTargetDp=48\ncompactUiState=foreground-tagged-fresh\n"
        "exactGalleryShareUserActions=1\nexactGalleryShare=read-only-private-copy\n"
        "galleryShareRecipientStarted=false\ngalleryReviewKeepsExportWindow=true\n"
        "cancelledCopyKeepsPreviousCheckInSameStudio=true\ncancelledCopyAddedNoGalleryImage=true\n"
        "motionTabToOrbitMs=299\nendToPlayheadMs=51\nexportToGalleryActionMs=311\nsaveToConfirmedGalleryMs=767\n"
        "reviewToVerifiedPreviewMs=93\nshareToChooserRequestMs=82\n"
    )

    def test_reports_real_action_count_and_monotonic_times(self):
        result = verify_compact_still_journey(self.GOOD)
        self.assertEqual(5, result["guestActions"])
        self.assertTrue(result["matchesSelectedPlayhead"])
        self.assertFalse(result["scrolled"])
        self.assertEqual(767, result["observedMs"]["saveToConfirmedGalleryMs"])
        self.assertEqual(1, result["galleryReviewActions"])
        self.assertEqual("foreground-tagged-touch", result["input"])
        self.assertEqual(48, result["minimumTargetDp"])
        self.assertEqual("foreground-tagged-fresh", result["visibleUiState"])
        self.assertEqual(93, result["observedMs"]["reviewToVerifiedPreviewMs"])
        self.assertEqual(1, result["galleryShareActions"])
        self.assertFalse(result["shareRecipientStarted"])
        self.assertTrue(result["galleryReviewKeptExportWindow"])
        self.assertTrue(result["cancelledCopyKeptPreviousCheckInSameStudio"])
        self.assertTrue(result["cancelledCopyAddedNoGalleryImage"])
        self.assertEqual(82, result["observedMs"]["shareToChooserRequestMs"])

    def test_canonical_milestone_order_is_the_android_order(self):
        source = (Path(__file__).resolve().parents[1] /
            "app/src/androidTest/java/com/androidmocks/app/RecordingSystemPickerTest.kt").read_text()
        # Exercise the producer's string literals rather than letting two
        # hand-authored Python copies agree on the wrong order.
        prefix = source.index('return "motionExportUserActions=5')
        end = source.index("steps.entries.joinToString", prefix)
        markers = "".join(re.findall(r'"([^"\n]*)"', source[prefix:end])).replace(r"\n", "\n")
        self.assertEqual(self.GOOD.splitlines()[:len(markers.splitlines())], markers.splitlines())
        durations = "\n".join(self.GOOD.splitlines()[len(markers.splitlines()):]) + "\n"
        self.assertEqual(1, verify_compact_still_journey(markers+durations)["galleryShareActions"])

    def test_needs_a_visible_exact_png_unchanged_project_and_cleanup(self):
        for variant in (
            self.GOOD.replace("compactNoScroll=true", "compactNoScroll=false"),
            self.GOOD.replace("exactVisiblePlayheadPng=true", "exactVisiblePlayheadPng=false"),
            self.GOOD.replace("originalSceneUnchanged=true\n", ""),
            self.GOOD.replace("syntheticImageRemoved=true\n", ""),
            self.GOOD.replace("exactGalleryReviewUserActions=1\n", ""),
            self.GOOD.replace("exactGalleryShareUserActions=1", "exactGalleryShareUserActions=2"),
            self.GOOD.replace("exactGalleryShare=read-only-private-copy", "exactGalleryShare=raw-gallery-uri"),
            self.GOOD.replace("galleryShareRecipientStarted=false", "galleryShareRecipientStarted=true"),
            self.GOOD.replace("galleryReviewKeepsExportWindow=true\n", ""),
            self.GOOD.replace("galleryReviewKeepsExportWindow=true", "galleryReviewKeepsExportWindow=false"),
            self.GOOD.replace("cancelledCopyKeepsPreviousCheckInSameStudio=true", "cancelledCopyKeepsPreviousCheckInSameStudio=false"),
            self.GOOD.replace("cancelledCopyAddedNoGalleryImage=true\n", ""),
            self.GOOD.replace("shareToChooserRequestMs=82\n", ""),
            self.GOOD.replace("foreground-tagged-touch", "unverified-coordinates"),
            self.GOOD.replace("compactMinimumTargetDp=48", "compactMinimumTargetDp=47"),
            self.GOOD.replace("foreground-tagged-fresh", "cached-or-internal"),
            self.GOOD.replace("reviewToVerifiedPreviewMs=93\n", ""),
            self.GOOD.replace("endToPlayheadMs=51", "endToPlayheadMs=-1"),
            self.GOOD.replace("endToPlayheadMs=51", "motionTabToOrbitMs=51"),
            self.GOOD + "saveToConfirmedGalleryMs=2\n",
        ):
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                verify_compact_still_journey(variant)


if __name__ == "__main__":
    unittest.main()
