"""Fail-closed receipt for focused AndroidJUnitRunner raw instrumentation runs."""
import argparse
import hashlib
import struct
import json
import re
from pathlib import Path


SUITES = {
    "studio": {
        "StudioIntegrationTest": (
            "boundedPhotoDecodeFitAndLiveReplacement",
            "transparentStillHasAlphaAndPreservesViewport",
            "gradientExportHasColorVariationAndTransparentModeExcludesIt",
            "contactShadowsKeepScreenAndTransparentExportAcrossDeviceReplacement",
            "timelineScrubUsesDisplayedPoseAndDoesNotPolluteUndo",
            "draggingAndReversingMotionNeverArmAPoseDifferentFromTheRenderedCamera",
            "duplicateSameAngleUndoKeepsTimingOnTheOriginalPose",
            "switchingMockupKeepsTheSelectedMotionAngleThroughUndoAndRedo",
            "exactPausedMotionReviewSurvivesRecreationAndCannotFollowAnotherProject",
            "freshStudioTaskRestoresTheExactPausedReviewAndReturnToEditClearsIt",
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
        ),
        "StillShareProviderTest": (
            "bothStillFormatsUseOnePrivateReadOnlyUri",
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


def verify_gallery_process_death(stopped: str, resumed: str) -> dict:
    pid = re.fullmatch(r"([1-9][0-9]{0,8})\n", stopped)
    fresh = re.fullmatch(r"stoppedPid=([1-9][0-9]{0,8})\nrestartedPid=([1-9][0-9]{0,8})\n"
                         "wrongProjectNoCheck=true\npreviewOnlyAfterExplicitCheck=true\n"
                         "bothProjectsExactVisibleBytes=true\noneSyntheticRowPerProject=true\nsyntheticRowsRemoved=true\n", resumed)
    if not pid or not fresh or pid[1] != fresh[1] or fresh[1] == fresh[2]:
        raise ValueError("missing exact Gallery recovery across a verified process replacement")
    return {"stoppedPid": int(fresh[1]), "restartedPid": int(fresh[2]), "actions": 2,
            "sameProjectOnly": True, "projectsWithExactBytes": 2, "noDuplicate": True, "syntheticCleanup": True}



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


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=SUITES)
    parser.add_argument("log", type=Path, nargs="?")
    receipts = parser.add_mutually_exclusive_group()
    receipts.add_argument("--journey", type=Path, help="verify the test-owned compact recording journey receipt")
    receipts.add_argument("--still-journey", type=Path, help="verify the test-owned compact playhead-to-Gallery receipt")
    receipts.add_argument("--gallery-process", type=Path, nargs=2,
                          metavar=("HOST_STOPPED_PID", "GUEST_RECOVERY"), help="verify the separate stop and relaunch receipts")
    receipts.add_argument("--gallery-retry-proof", type=Path, metavar="DIRECTORY",
                          help="verify exact host digests from the successful native persistence suite")
    args = parser.parse_args()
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
            result = verify_gallery_process_death(*(path.read_text() for path in args.gallery_process))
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
