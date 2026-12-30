"""Fail-closed receipt for focused AndroidJUnitRunner raw instrumentation runs."""
import argparse
import hashlib
import struct
import json
import re
from pathlib import Path


SUITES = {
    "stage-cinema": {
        "FixedStageCinemaTest": (
            "nativePanoramaRetryKeepsTheFirstSlideAndReusesItsExactSeams",
            "reviewsAndReopensAnEditedCinemaKeyframeWithoutChangingTheSourceStage",
            "samplesRealFilamentLightAndLensBlurAndExportsTheSameSelectedMoment",
        ),
    },
    "two-device-stage": {
        "FixedStageEditorUiTest": (
            "projectsRouteTwoIndependentScreensThroughRotationAndReopen",
            "stageLibraryCopiesTwoDeviceProjectAndSavesOnlyTheChosenThirdScreen",
        ),
        "FixedStageNativeTest": (
            "v8ReloadRendersIndependentScreensAndReplacingSlotTwoPreservesSlotOne",
            "v9ThreeDeviceCopyRendersAndRetainsEveryIndependentScreen",
        ),
    },
    "studio": {
        "StudioIntegrationTest": (
            "boundedPhotoDecodeFitAndLiveReplacement",
            "stalledRendererRetryKeepsTheExactPausedProjectAndScreen",
            "animatedScreenSelectionPreservesAuthoredSceneAndAllowsAnExplicitStaticRetry",
            "undoRemoveScreenRestoresExactImageWithoutRevertingTheSceneOrFollowingTheProjectSwitch",
            "transparentStillHasAlphaAndPreservesViewport",
            "gradientExportHasColorVariationAndTransparentModeExcludesIt",
            "contactShadowsKeepScreenAndTransparentExportAcrossDeviceReplacement",
            "timelineScrubUsesDisplayedPoseAndDoesNotPolluteUndo",
            "draggingAndReversingMotionNeverArmAPoseDifferentFromTheRenderedCamera",
            "duplicateSameAngleUndoKeepsTimingOnTheOriginalPose",
            "switchingMockupKeepsTheSelectedMotionAngleThroughUndoAndRedo",
            "selectingMotionCameraRestoresTheExportedPoseAndEditTargetThroughUndoRedo",
            "delayedPoseControlsCannotRetimeOrDeleteAnotherRenderedRevision",
            "exactPausedMotionReviewSurvivesRecreationAndCannotFollowAnotherProject",
            "freshStudioTaskRestoresTheExactPausedReviewAndReturnToEditClearsIt",
            "visibleMotionEditSurvivesRecreateWhenAutosaveFailsAndRetriesItsExactBytes",
            "explicitRecoveryCopyOpensFromTheRealReceiptWithoutSavingTheBlockedSource",
            "recoveryCopyConfirmedBeforeRotationStaysReviewableWhileItsWriteIsPending",
            "customMotionCurveSurvivesDurableSaveForkAndNativeRestore",
            "motionTrimCancelUndoAndRedoKeepTheReviewedStillAndOriginalInPoint",
            "pausedMotionLookEditsAndHistoryKeepTheExactExportedPose",
            "screenCropAndStillFramingUndoTogetherWithoutLosingThePausedPose",
            "opticalFocusKeepsTransparentReadbackAndRetainedEngine",
            "launchSwitchZoomUndoWithoutRecreatingEngine",
        ),
    },
    "persistence": {
        "ProjectPersistenceTest": (
            "schemaSixMigratesAndRecoversExportPreferences",
            "persistOneRetimedMotionAndKeepItsDormantMoveAndOutputRecipe",
            "previewTakePersistsTheStillCameraWithoutReauthoringMotion",
            "confirmationSavesOnlyTrimmedMotionAndLeavesOriginalInProjectBackup",
        ),
        "RecordingFrameSourceTest": (
            "actualVfrBFramesAndAnonymousFile",
            "singleDecoderReturnsOnlyExactTrimmedMarkersAndCancelsWithoutAPartialLoop",
            "controllerCancelsOldLoopAndCommitsOnlyExplicitlyInspectedFullSizeStill",
            "cancelledBlockedProviderDoesNotHoldDecoderOrReplaceNewRecording",
            "seekLaterGopAndApplyTheContainerRotationExactlyOnce",
            "fourSecondSixtyFpsLoopRetainsEveryFrameUnderTheFixedBudget",
            "malformedAndCancelledReadLeaveNoNamedOriginal",
        ),
        "OriginalMediaRecoveryTest": (
            "repairTheSameSourceWithoutWritingProjectRevisions",
            "keepEditedSceneAndOutputAfterMissingImageAndExactRelink",
            "cancelledBlockedRelinkCannotClaimTheNextExactImage",
        ),
        "GalleryStillCommitTest": (
            "recreatedStudioWaitsForOriginalProjectBeforePublishingItsEncodedStill",
            "cancelledStudioFilesAttemptKeepsGalleryReviewWithoutRegrantingShare",
            "freshCheckpointRechecksTheExactVisibleRowAfterALostResult",
            "recoversAConfirmedVisibleImageWhenTheVisibilityReplyIsLost",
            "productionGalleryWriterConfirmsItsExactVisibleImage",
            "acknowledgedVisibleRowWithChangedBytesIsNotReportedSavedOrDeleted",
            "pendingGalleryCancellationRollsBackItsRowAndAFreshRetryCommitsExactBytes",
            "cancellingAfterGalleryRecoveryDraftKeepsEarlierStillAndRetryVerifiable",
            "uncertainGallerySaveRechecksOnlyItsExactVisibleImageWithoutWritingAgain",
            "reviewedGalleryImageCannotShareAfterPauseOrIfItsBytesChange",
            "rollbackRemovesOnlyItsStillPendingRow",
        ),
        "ScreenshotRegistryContractTest": (
            "restoredAndFreshPhotoResultsAreDispatchedToTheirOwnKey",
        ),
        "StillFilesProviderTest": (
            "emptyDownloadAcceptsExactPngButExistingBytesAndPipeArePreserved",
        ),
        "StillFilesRegistryTest": (
            "delayedRetiredSelectionCannotClaimTheNewSameFormatBytes",
            "earlyReturnedFilesGrantWaitsAndCannotPublishIntoAnotherStudio",
            "recreatedStudioBlocksFilesAndShareUntilTheBoundProjectActuallyLoads",
            "directShareWaitsForTopResumedAndRevokedCopyCannotLaunch",
            "stoppingStudioRetiresShareButKeepsExplicitFilesHandoff",
        ),
        "StillShareProviderTest": (
            "bothStillFormatsUseOnePrivateReadOnlyUri",
        ),
    },
    "split-screen-share": {
        "StillShareSplitScreenTest": (
            "splitTaskFocusLossRevokesReadyShareWithoutReplayingIt",
        ),
    },
    "gallery-process-death": {
        "GalleryStillProcessDeathTest": (
            "freshStudioOffersOnlyItsOriginalGalleryStillAndChecksItOnDemand",
        ),
    },
    "codec-probe": {
        "EncoderSurfaceProbeTest": (
            "directSwapchainPreservesPresentationTimes",
            "directSwapchainPreservesRenderedFrameIdentities",
        ),
    },
    "codec-720-diagnostic": {
        "Encoder720pProbeTest": (
            "cancelAfterNativeOutputAndRetryTheExact720pMarkerSequence",
        ),
    },
    "system-recording-picker": {
        "RecordingSystemPickerTest": (
            "heldVideoSelectionSurvivesRecreateAndOnlyReviewedFrameIsSaved",
        ),
    },
    "system-files-destination": {
        "StillSystemFilesTest": (
            "systemFilesCancelAndScopedCreateNeverOverwriteTheReturnedDocument",
        ),
    },
    "studio-motion-native": {
        "NativeMotionCandidateTest": (
            "studioMotionCancelsBeforePublicationAndRetriesExact720pWithItsScreen",
            "studioFullHdPortraitGalleryCancellationLeavesNoOutputAndFreshRetryKeepsExactMotion",
            "losingTheStudioWindowWhileResumedRollsBackVerifiedPendingMotion",
        ),
    },
}
# Explicit platform surface coverage; never infer support by skipping a test.
SUITES["persistence-min-sdk"] = {
    cls: SUITES["persistence"][cls]
    for cls in (
        "ProjectPersistenceTest", "RecordingFrameSourceTest", "OriginalMediaRecoveryTest",
        "ScreenshotRegistryContractTest", "StillFilesRegistryTest", "StillShareProviderTest",
    )
}
PREFIX = "com.androidmocks.app."


def verify_instrumentation(output: str, expected: dict) -> list[str]:
    keys = {(PREFIX + cls, test) for cls, tests in expected.items() for test in tests}
    starts, finished = set(), set()
    statuses, run_codes, summaries = {}, [], []
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, sep, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if sep and key in {"class", "test", "numtests"}:
                if key in statuses:
                    raise ValueError(f"duplicate status field {key}")
                statuses[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            code = line.removeprefix("INSTRUMENTATION_STATUS_CODE:").strip()
            test = (statuses.get("class"), statuses.get("test"))
            if test not in keys or statuses.get("numtests") != str(len(keys)):
                raise ValueError(f"unexpected test identity or suite size: {test}")
            if code == "1" and test not in starts:
                starts.add(test)
            elif code == "0" and test in starts and test not in finished:
                finished.add(test)
            else:
                raise ValueError(f"non-passing, unpaired, or duplicate status {code}: {test}")
            statuses = {}
        elif line.startswith("INSTRUMENTATION_CODE:"):
            run_codes.append(line.removeprefix("INSTRUMENTATION_CODE:").strip())
        elif line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:")):
            raise ValueError("instrumentation failed to run")
        elif line.startswith("OK ("):
            summaries.append(line)
    noun = "test" if len(keys) == 1 else "tests"
    if (statuses or keys != starts or keys != finished or run_codes != ["-1"]
            or summaries != [f"OK ({len(keys)} {noun})"]):
        raise ValueError("incomplete, skipped, or failed suite")
    return [f"{cls}#{test}" for cls, test in sorted(finished)]


def verify_timed_journey(receipt: str, milestones: list[str], timings: tuple[str, ...]) -> dict:
    lines = receipt.splitlines()
    if not receipt.endswith("\n") or len(lines) != len(milestones) + len(timings) or lines[:len(milestones)] != milestones:
        raise ValueError("missing exact journey milestones")
    result = {}
    for key, line in zip(timings, lines[len(milestones):]):
        match = re.fullmatch(rf"{key}=(0|[1-9][0-9]{{0,5}})", line)
        if match is None or int(match[1]) > 120_000:
            raise ValueError(f"invalid monotonic duration: {key}")
        result[key] = int(match[1])
    return result


def verify_recording_journey(receipt: str) -> dict:
    durations = verify_timed_journey(receipt, [
        "realPickerOwnerVerified=true",
        "recreatedStudio=true",
        "confirmedSyntheticFrameAt80ms=true",
        "accessibleEntryWithoutScroll=true",
        "userActions=4",
    ], ("tapToPickerMs", "recreateToPickerMs", "selectToReviewMs", "useToPersistMs"))
    return {"guestActions": 4, "scrolledToEntry": False, "confirmedFrameMs": 80, "observedMs": durations}


def verify_compact_still_journey(receipt: str) -> dict:
    durations = verify_timed_journey(receipt, [
        "motionExportUserActions=5",
        "compactNoScroll=true",
        "exactVisiblePlayheadPng=true",
        "originalSceneUnchanged=true",
        "syntheticImageRemoved=true",
        "exactGalleryReviewUserActions=1",
        "compactInput=foreground-tagged-touch",
        "compactMinimumTargetDp=48",
        "compactUiState=foreground-tagged-fresh",
        "exactGalleryShareUserActions=1",
        "exactGalleryShare=read-only-private-copy",
        "galleryShareRecipientStarted=false",
        "galleryReviewKeepsExportWindow=true",
        "cancelledCopyKeepsPreviousCheckInSameStudio=true",
        "cancelledCopyAddedNoGalleryImage=true",
    ], ("motionTabToOrbitMs", "endToPlayheadMs", "exportToGalleryActionMs", "saveToConfirmedGalleryMs",
        "reviewToVerifiedPreviewMs", "shareToChooserRequestMs"))
    return {"guestActions": 5, "scrolled": False, "matchesSelectedPlayhead": True,
            "galleryReviewActions": 1, "galleryShareActions": 1, "shareRecipientStarted": False, "input": "foreground-tagged-touch", "minimumTargetDp": 48,
            "visibleUiState": "foreground-tagged-fresh", "galleryReviewKeptExportWindow": True,
            "cancelledCopyKeptPreviousCheckInSameStudio": True, "cancelledCopyAddedNoGalleryImage": True,
            "observedMs": durations}


def verify_gallery_process_death(stopped: str, resumed: str, directory: Path) -> dict:
    pid = re.fullmatch(r"([1-9][0-9]{0,8})\n", stopped)
    fresh = re.fullmatch(r"stoppedPid=([1-9][0-9]{0,8})\nrestartedPid=([1-9][0-9]{0,8})\n"
                         "wrongProjectNoCheck=true\npreviewOnlyAfterExplicitCheck=true\n"
                         "bothProjectsExactVisibleBytes=true\noneSyntheticRowPerProject=true\nsyntheticRowsRemoved=true\n"
                         "failedStudioEditRecoveredAsSeparateExactCopy=true\nnewFailedScreenKeptExactOwnedBytes=true\n"
                         r"damagedScreenLayoutRenderedWithoutOriginalImage=true\n"
                         r"fullRecoveryGalleryPng=([1-9][0-9]{0,3})x([1-9][0-9]{0,3}):([0-9a-f]{64})\n"
                         r"retryRecoveryGalleryPng=([1-9][0-9]{0,3})x([1-9][0-9]{0,3}):([0-9a-f]{64})\n"
                         r"recoveredGalleryCancelPreservedFirst=true\n"
                         r"layoutRecoveryGalleryPng=([1-9][0-9]{0,3})x([1-9][0-9]{0,3}):([0-9a-f]{64})\n", resumed)
    if not pid or not fresh or pid[1] != fresh[1] or fresh[1] == fresh[2]:
        raise ValueError("missing exact Gallery recovery across a verified process replacement")
    exports = {}
    names = {f"recovered-gallery-{kind}.png" for kind in ("full", "retry", "layout")}
    if {file.name for file in directory.iterdir()} != names:
        raise ValueError("expected exactly the full, retry, and layout recovery Gallery images")
    for kind, offset in (("full", 3), ("retry", 6), ("layout", 9)):
        name = f"recovered-gallery-{kind}.png"
        path = directory / name
        if path.is_symlink() or not path.is_file():
            raise ValueError(f"invalid recovered Gallery file: {name}")
        cap = 6 * 1024 * 1024
        with path.open("rb") as stream:
            data = stream.read(cap + 1)
        size = (int(fresh[offset]), int(fresh[offset + 1]))
        digest = hashlib.sha256(data).hexdigest()
        if (not 45 <= len(data) <= cap or max(size) != 1440
                or not data.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR")
                or not data.endswith(b"\x00\x00\x00\x00IEND\xaeB\x60\x82")
                or struct.unpack(">II", data[16:24]) != size or digest != fresh[offset + 2]):
            raise ValueError(f"recovered {kind} Gallery PNG differs from the native row receipt")
        exports[kind] = {"width": size[0], "height": size[1], "sha256": digest, "bytes": len(data)}
    if (exports["full"]["width"], exports["full"]["height"]) != (exports["retry"]["width"], exports["retry"]["height"]):
        raise ValueError("the fresh retry did not keep the recovered framing")
    if exports["layout"]["sha256"] in (exports["full"]["sha256"], exports["retry"]["sha256"]):
        raise ValueError("the recovered image and image-free layout cannot export identical pixels")
    return {"stoppedPid": int(fresh[1]), "restartedPid": int(fresh[2]), "actions": 2,
            "sameProjectOnly": True, "projectsWithExactBytes": 2, "noDuplicate": True, "syntheticCleanup": True,
            "failedStudioEditRecoveredAsSeparateExactCopy": True, "newFailedScreenKeptExactOwnedBytes": True,
            "damagedScreenLayoutRenderedWithoutOriginalImage": True, "recoveredGalleryCancelPreservedFirst": True,
            "recoveredGalleryExports": exports}



GALLERY_RETRY_IMAGES = (
    "first-expected.png", "first-after-cancel.png", "first-after-retry.png",
    "retry-expected.png", "retry-visible.png",
)
GALLERY_RETRY_COMPLETED = (
    b"cancelledRowAbsent=true\npreviousOnlyForOriginalProject=true\nfixtureRowsCleaned=true\n"
)


def verify_gallery_retry_proof(directory: Path) -> dict:
    """Digest bounded synthetic pixels independently, after the exact test's cleanup."""
    expected = {"completed.txt", *GALLERY_RETRY_IMAGES}
    if {p.name for p in directory.iterdir()} != expected:
        raise ValueError("incomplete Gallery retry evidence")
    completed = directory / "completed.txt"
    if completed.is_symlink() or not completed.is_file():
        raise ValueError("invalid Gallery lifecycle receipt")
    with completed.open("rb") as stream:
        if stream.read(len(GALLERY_RETRY_COMPLETED) + 1) != GALLERY_RETRY_COMPLETED:
            raise ValueError("missing exact Gallery cancellation and cleanup")
    images = {}
    for name in GALLERY_RETRY_IMAGES:
        path = directory / name
        if path.is_symlink() or not path.is_file():
            raise ValueError(f"invalid synthetic Gallery file {name}")
        with path.open("rb") as stream:
            data = stream.read(4097)
        if (not 45 <= len(data) <= 4096 or
                not data.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR") or
                struct.unpack(">II", data[16:24]) != (2, 2) or
                not data.endswith(b"\x00\x00\x00\x00IEND\xaeB\x60\x82")):
            raise ValueError(f"not a bounded 2x2 synthetic PNG: {name}")
        images[name] = data
    first, after_cancel, after_retry, retry, retry_visible = images.values()
    if first != after_cancel or first != after_retry or retry != retry_visible or first == retry:
        raise ValueError("Gallery first/retry bytes do not match the distinct expected images")
    return {"cancelledRowAbsent": True, "sameProjectOnly": True, "syntheticCleanup": True,
            "images": {name: {"sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data)}
                       for name, data in images.items()}}


def verify_split_screen_share(receipt: str) -> dict:
    """Bind the Android multi-resume handoff to two disjoint tasks and exact bytes."""
    if not receipt or len(receipt) > 2048:
        raise ValueError("missing or oversized split-screen Share receipt")
    value = json.loads(receipt)
    fields = {"studioTask", "adjacentTask", "studioBounds", "adjacentBounds", "chooserCounts",
              "bothResumedOnLoss", "inactiveCopyRemoved", "preSplitCopyRemoved", "sameProject",
              "abandonedSha256", "expectedSha256", "readbackSha256", "bytes"}
    if not isinstance(value, dict) or set(value) != fields:
        raise ValueError("unexpected split-screen Share keys")
    if any(type(value[key]) is not int or value[key] <= 0 for key in ("studioTask", "adjacentTask")):
        raise ValueError("invalid Android split task identity")
    if value["studioTask"] == value["adjacentTask"]:
        raise ValueError("window focus must move between distinct Android tasks")
    first, second = value["studioBounds"], value["adjacentBounds"]
    for bounds in (first, second):
        if (not isinstance(bounds, list) or len(bounds) != 4 or any(type(n) is not int for n in bounds)
                or not (bounds[0] < bounds[2] and bounds[1] < bounds[3])):
            raise ValueError("invalid split-screen pane bounds")
    if max(first[0], second[0]) < min(first[2], second[2]) and max(first[1], second[1]) < min(first[3], second[3]):
        raise ValueError("Studio and competing task must occupy disjoint panes")
    counts = value["chooserCounts"]
    if not isinstance(counts, list) or any(type(n) is not int for n in counts) or counts != [0, 0, 1]:
        raise ValueError("stale Share opened a chooser, replayed on refocus, or the fresh retry failed")
    if any(value[key] is not True for key in ("bothResumedOnLoss", "inactiveCopyRemoved", "preSplitCopyRemoved", "sameProject")):
        raise ValueError("split-screen retirement or same-project evidence was not observed")
    expected, read, abandoned = (value[key] for key in ("expectedSha256", "readbackSha256", "abandonedSha256"))
    if (not all(isinstance(digest, str) and re.fullmatch(r"[0-9a-f]{64}", digest)
                for digest in (expected, read, abandoned))
            or expected != read or expected == abandoned or type(value["bytes"]) is not int
            or not 45 <= value["bytes"] <= 4096):
        raise ValueError("fresh exact Share bytes did not differ from the retired copy")
    return value


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=SUITES)
    parser.add_argument("log", type=Path, nargs="?")
    receipts = parser.add_mutually_exclusive_group()
    receipts.add_argument("--journey", type=Path, help="verify the test-owned compact recording journey receipt")
    receipts.add_argument("--still-journey", type=Path, help="verify the test-owned compact playhead-to-Gallery receipt")
    receipts.add_argument("--gallery-process", type=Path, nargs=3,
                          metavar=("HOST_STOPPED_PID", "GUEST_RECOVERY", "GALLERY_IMAGES"),
                          help="verify the stop/relaunch receipts and both exact copied Gallery outputs")
    receipts.add_argument("--gallery-retry-proof", type=Path, metavar="DIRECTORY",
                          help="verify exact host digests from the successful native persistence suite")
    receipts.add_argument("--split-share", type=Path, help="verify real adjacent Android panes and the exact Share receipt")
    args = parser.parse_args()
    if args.split_share:
        if args.suite != "split-screen-share" or not args.log:
            parser.error("split-screen Share proof requires the exact adjacent task instrumentation log")
        try:
            verify_instrumentation(args.log.read_text(), SUITES["split-screen-share"])
            result = verify_split_screen_share(args.split_share.read_text())
        except (OSError, ValueError) as failure:
            parser.exit(1, f"{args.suite}: {failure}\n")
        print(json.dumps(result, indent=2))
        return
    if args.gallery_retry_proof:
        if args.suite != "persistence" or not args.log:
            parser.error("Gallery retry proof requires the exact native persistence test log")
        try:
            verify_instrumentation(args.log.read_text(), SUITES["persistence"])
            result = verify_gallery_retry_proof(args.gallery_retry_proof)
        except (OSError, ValueError) as failure:
            parser.exit(1, f"{args.suite}: {failure}\n")
        print(json.dumps(result, indent=2))
        return
    if args.gallery_process:
        if args.suite != "gallery-process-death" or args.log:
            parser.error("Gallery process validation requires only the Gallery process death suite")
        try:
            stopped, resumed, directory = args.gallery_process
            result = verify_gallery_process_death(stopped.read_text(), resumed.read_text(), directory)
        except (OSError, ValueError) as failure:
            parser.exit(1, f"{args.suite}: {failure}\n")
        print(json.dumps(result, indent=2))
        return
    receipt = args.journey or args.still_journey
    if receipt:
        if args.suite != "system-recording-picker" or args.log:
            parser.error("journey validation requires only the system-recording-picker suite")
        try:
            verify = verify_recording_journey if args.journey else verify_compact_still_journey
            result = verify(receipt.read_text())
        except (OSError, ValueError) as failure:
            parser.exit(1, f"{args.suite}: {failure}\n")
        print(json.dumps(result, indent=2))
        return
    expected = SUITES[args.suite]
    if args.log is None:
        print(",".join(PREFIX + cls for cls in expected))
        return
    try:
        tests = verify_instrumentation(args.log.read_text(), expected)
    except ValueError as failure:
        parser.exit(1, f"{args.suite}: {failure}\n")
    print(json.dumps({"suite": args.suite, "passed": len(tests), "tests": tests}, indent=2))


if __name__ == "__main__":
    main()
