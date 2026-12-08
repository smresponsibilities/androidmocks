# User assistance required

Only tasks requiring hardware/authority are requested. Engineering owns code, CI, artifacts, dependency review, docs, test fixtures and official policy research.

| Action | Evidence to return | Blocks |
| --- | --- | --- |
| Install preview APK on physical Android; execute physical plan | Model/GPU, OS, pass/fail and redacted recording/logs | Physical release gate |
| Provide or test real SDR AVC/HEVC and known HDR examples (synthetic/non-sensitive preferred) | Codec/transfer metadata, result and rejection screen | Video release gate |
| Choose GitHub preview vs public GitHub/Play distribution, package identity | Explicit choice | Production signing/distribution |
| Generate and securely retain permanent signing key offline or select approved signing workflow | Confirmation and public certificate fingerprint only; never key/password | Update-compatible release |
| Optional matched PoseKit still/video comparison using same synthetic input | Exported files, no proprietary assets reused | Quality comparison, not mandatory store submission |

No request for manual repo audit or CI inspection. Physical second GPU can be borrowed or obtained through authorized testing; do not claim it was tested.
