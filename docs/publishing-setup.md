# Setting up automatic CurseForge and Nexus uploads

For whoever reviews this and owns the accounts. Until every step for a site is done, nothing is sent
there: `distribution.properties` says `curseforge_publishing=disabled` and `nexus_publishing=disabled`.
No environment, secret or key has been created by the coding agent, and none should be.

## How it runs

1. The **Release** workflow makes a GitHub release on `main`, as before.
2. When it finishes, **CurseForge publish** and **Nexus publish** each start on their own. Their `plan` job
   has no secret. It finds the release that run made, checks the jar and shows what would be sent.
3. If that site is enabled, its `send` job waits for a reviewer, checks everything again and uploads.

The two share nothing at run time. If one fails, the other carries on, and each is retried alone.

A run that made no release does nothing. Pull requests can't start either workflow, and no jar is built in
them: they only pass on the asset that GitHub's own release bot attached to a release on `main`.

## 1. Two GitHub environments

Settings > Environments. Make both **before** turning a site on: GitHub creates a missing environment by
itself, without any protection.

| Setting | `curseforge` | `nexus` |
| --- | --- | --- |
| Deployment branches and tags | Selected: branch `main` only, no tag rule | the same |
| Required reviewers | at least one person, see below | the same |
| Prevent self-review | on, if the reviewer isn't the account that merges | the same |
| Allow administrators to bypass | off | off |
| Environment secret | `CURSEFORGE_TOKEN` | `NEXUSMODS_API_KEY` |

- Store each value only as that environment's secret. A repository or organization secret of the same name
  would be readable by other workflows.
- **Choose a reviewer account that coding agents don't use.** An agent that acts as the reviewer could
  approve its own upload. If agents share the owner's account, the reviewer should be a second account.
- Protect `main` too (pull requests with a review), since the send jobs run the code that is on `main`.
- An environment named `curseforge-record` appears after the first CurseForge upload. It only holds the
  upload history, needs no secret, and nothing waits on it.

## 2. The smallest credential each site offers

Neither site documents a key limited to one project or to uploading, so treat both as able to do whatever
their account can. The environment is what limits them here.

- **CurseForge:** an API token from the author site, <https://authors.curseforge.com/account/api-tokens>.
- **Nexus Mods:** the account's personal API key, from its API keys page.

Give this repository its own token where the site allows several, so it can be revoked alone. Which steps see
them: the CurseForge token reaches only the upload step. The Nexus key reaches the step before the upload,
Nexus's own action, and the step after it. No step has both a site's credential and the GitHub token.

What each job may do on GitHub:

| Job | Permissions | Secret |
| --- | --- | --- |
| both `plan` jobs | `contents: read` (CurseForge also `deployments: read`) | none |
| CurseForge `send` | `contents: read`, `deployments: write` for the upload history | `CURSEFORGE_TOKEN` |
| CurseForge `settle` | `contents: read`, `deployments: write` | none |
| Nexus `send` | `contents: read` | `NEXUSMODS_API_KEY` |

Actions are pinned to full commits. Nexus's action is `Nexus-Mods/upload-action` at
`63b8e77630af2d367f4c5bb27a5f5f926485d427` (November 23, 2026). Its published bundle was read against its
source: it contacts only `api.nexusmods.com` and the upload addresses that API hands out. The bundle was not
rebuilt from source. Read the changes again before moving the pin.

Don't use debug logging in the Nexus workflow. The action writes its request headers, key included, as debug
lines. GitHub masks secrets, and the job also stops before using the key while debug logging is on.

## 3. Turn a site on

One reviewed pull request per site, changing only `distribution.properties`:

- **CurseForge**, only after its moderators approve the project: `curseforge_project_id` and
  `curseforge_project_slug` from the project's own page, and `curseforge_publishing=enabled`. 0.8.0 was
  uploaded there by hand, so first run the workflow with version 0.8.0 and `found` set to `sent`.
- **Nexus:** `nexus_file_id` and `nexus_publishing=enabled`. The file ID is behind the "Advanced" option on
  the mod page's Files tab. The numbers in the page's links (mod 1624, file 5898) are not it. A wrong ID stops
  the run, because it has to belong to mod 1624.

Merging that pull request sends nothing: it has no changelog fragment, so it makes no release. The next release
is the first one offered. To send an existing version, run the workflow by hand on `main` with `send` on.

First try each workflow by hand with `send` off. For Nexus, a safe first real run is 0.8.0 with `send` on: that
version is already there, so the run proves the key, the file ID and the approval without uploading.

## Before approving

Open the waiting run and read the `plan` summary: version, jar sha256, release type and required mods. The
upload stops if the jar isn't the one shown there.

- **Nexus has no way to hold a file back.** It becomes public after the virus scan, so this approval is the
  last look.
- **CurseForge** files are sent marked for manual release: after approval there, someone still releases them.
  That is a choice, `isMarkedForManualRelease` in `scripts/curseforge_release.py`.

## When something goes wrong

| What happened | What to do |
| --- | --- |
| A check failed, or the site refused the upload | Fix the cause and run that workflow by hand with `send` on. Nothing was kept. |
| Nexus: timeout or lost answer | Nothing to decide. The last step asks Nexus whether the version arrived. If it did, the run finishes it. If not, the run fails and can be started again; it looks first. |
| Nexus: file there, changelog or requirements missing | Run it again. It adds only what is missing. |
| CurseForge: timeout or lost answer | CurseForge can't be asked, so the version is blocked. Look at the project's Files page, processing files included, then run the workflow with `found` set to `sent` or `not-sent`. After `not-sent` it can be sent again. |
| A version is already on the site | It is skipped, or the run stops if the jar differs. An earlier version is never replaced, archived or deleted. To correct a release, make a new version. |

To stop everything, set the site to `disabled` on `main`, or revoke its key on the site. That also stops a run
that is still waiting for approval, because it reads the setting again.

## What has and hasn't been proven

Proven offline in CI, with made-up credentials: which events and releases count, the exact file, repeats, lost
answers, refusals, and Nexus's real action against a pretend Nexus. Only the first real run can prove that the
credentials work, that Nexus accepts the file ID and lists a new version within about 90 seconds, that
CurseForge accepts the metadata, and that the environment rules above are set as written.
