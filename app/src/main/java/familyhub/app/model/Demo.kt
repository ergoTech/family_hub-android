package familyhub.app.model

import familyhub.fakehub.DemoWords
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario

/**
 * The environment of the demo (`AppEnvironment.demo` of `fh:ios/FamilyHub/Model/Demo.swift`, family-hub v1.16.0): a
 * [FakeHub] with the made-up family, and everything else in memory.
 *
 * Nothing leaves the device and nothing is kept: the hub is reached without a network, the sign-in keys are in memory
 * (no Keystore), the owner's prompt answers at once, and there are no snapshots and no icon files. It holds none of the
 * real saved hubs, sessions or keys, so the demo cannot reach them. [app] lends its words and language only.
 */
fun demoEnvironment(app: AppEnvironment, words: DemoWords): AppEnvironment = FakeAppEnvironment(
    hubs = listOf(FakeHub(scenario = Scenario.Demo, origin = FakeHub.DEMO_ORIGIN, demo = words, stepUpFresh = true, livePainter = DemoLivePainter)),
    language = app::language,
    words = { id, args -> app.text(id, *args.toTypedArray()) },
)
