# DeathsHelper_LD

MultiLoader (Fabric + NeoForge, Minecraft 1.21.1, Mojmap, Java 21), mod id `deathshelper_ld`, package
`net.ledok.deathshelperld`. Based on glisco's DeathLog (MIT, credited in LICENSE.txt/README) but a separate mod:
no compatibility with DeathLog's files, config, protocol or API is kept or wanted.

`common/` holds all logic and may only use vanilla + VectorLib's common API — no `net.fabricmc` / `net.neoforged`
imports; loader specifics go through the `platform/Platform` and `platform/Network` ServiceLoader interfaces or
plain glue in `fabric/` / `neoforge/`. Client-only code lives under `client/` and must never be reached from
server paths.

- Build: `./gradlew build` (jars in `fabric/build/libs`, `neoforge/build/libs`). VectorLib comes from mavenLocal:
  `./gradlew publishToMavenLocal` in `~/Projects/Mods/LeDok/Fabric/VectorLib` after bumping it.
- Test: `xvfb-run -a ./gradlew :fabric:runClient -Psmoke` / `:neoforge:runClient -Psmoke` (singleplayer, world
  `test` in the module's `run/saves`), `-PsmokeServer` against a dev server (`:<module>:runServer`, op the player).
  Grep the log for `[smoke]`.
- Log files carry a FormatRevision (`BaseDeathLogStorage`); bump it whenever the stored layout changes.
- Lang files: plain strings only; keep `en_us` and `uk_ua` in sync.
