# Agent instructions

Read README, ROADMAP, the backlog, applicable ADRs and tests before making changes. One bounded milestone per PR. Do not mark roadmap work complete without a linked commit and real evidence. Never claim a CI run or physical-device test that did not occur.

Keep Kotlin domain logic independent of Android and renderer APIs. Document units, threading and ownership before integrating GPU resources. Test a failing regression before a defect fix where feasible; retain existing gates. Do not add analytics, INTERNET permission, mandatory accounts or proprietary assets. Do not scrape competitor bundles, imitate branding or copy proprietary code. Use synthetic or explicitly licensed media only.

Every implementation PR states milestone/requirement IDs, alternatives, test commands/results, device details where applicable, known limitations and rollback. Do not merge failing checks. No paid tools or services without explicit approval. Never publish personal media, secrets, signing keys or unapproved assets.
