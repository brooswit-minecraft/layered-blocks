# Publishing Layered Blocks to CurseForge

The GitHub release is the original. `.github/workflows/curseforge-publish.yml` can send that same jar
to CurseForge through CurseForge's [official upload API][api]. It is off: `distribution.properties` says
`curseforge_publishing=disabled`, and it holds no project ID until CurseForge has approved the project.

The accounts, environment and switch are described in [publishing-setup.md](publishing-setup.md).

## What each run does

| Run | What happens |
| --- | --- |
| A Release run finished on `main` and made a release | Checks it. If publishing is enabled, checks again and uploads once. |
| A Release run that made no release | Nothing. |
| By hand, `send` off (default) | Checks the GitHub release and prints what would be sent. Doesn't contact CurseForge. |
| By hand, `send` on | The same as after a release. Fails while publishing is disabled. |
| By hand, `found` set | Records what a person saw on CurseForge. Sends nothing. |

Checks before anything can be sent:

- The release and its jar were published by GitHub's own release bot, from a tag on `main`.
- The jar is the GitHub release asset, and its sha256 is the one GitHub recorded when it was published.
  Releases from now on also carry a `.sha512` file, which must match too.
- The jar's own `neoforge.mods.toml` says `layeredslopes`, the same version, Minecraft `[1.21.1]` and
  NeoForge.
- Project, jar, metadata and publishing code are the ones the run checked first, and `main` still has publishing
  enabled for that project at the moment of sending.

What CurseForge is told:

- **Game versions:** 1.21.1, NeoForge, Client and Server. The run first checks that CurseForge knows each name.
- **Release type:** a full GitHub release is `release`. A GitHub prerelease is `alpha` when its version
  says alpha, otherwise `beta`.
- **Relations:** taken from the jar's required, optional and incompatible mods. Layered Blocks needs no
  other mod, so it has none. A jar that names a mod without a verified project in `CURSEFORGE_PROJECTS` stops.
- **Changelog:** the GitHub release notes.
- **Manual release:** off, so a file becomes public once CurseForge's moderators approve it.

A run counts as sent only when CurseForge answers with a file ID. If the answer is lost or unclear, the run
fails, says it doesn't know, and that version is blocked until a person has looked.

## What the API can't do

CurseForge's article describes no way to list a project's files, to name the project behind an ID, or to
read back the hash of an uploaded file. Instead, this repository keeps its own record: each upload is a GitHub
deployment of the release's tag, on the repository's Deployments page. A version recorded as sent is never
sent again. It can't know about a file someone uploaded by hand until that is recorded: run the workflow with
that version and `found` set to `sent`.

A person still has to check on CurseForge:

1. the project ID, before it is written into `distribution.properties`;
2. that no version uploaded there by hand is still unrecorded, before publishing is turned on;
3. after the first upload, that the file downloaded from CurseForge has the same sha256.

[api]: https://support.curseforge.com/support/solutions/articles/9000197321-curseforge-api
