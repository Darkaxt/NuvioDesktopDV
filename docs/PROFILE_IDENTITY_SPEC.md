# Profile identity

A profile's data belongs to the profile, not to its number. Today every store on the device is keyed by the number
(1 to 6). When a profile is deleted on another device and its number is used again before this device has looked, the
new profile gets the old one's accounts, keys, servers and history.

Own fix of audit findings; the owner did not ask for a feature. Applies to Windows, phone/tablet and TV. His standing
requests are in OWNER_REQUESTS.md. Status is only in the issues: NuvioDesktopDV #25, #47, #48, #49, #51 and
NuvioMobileDV #58 (phone) and the TV issue named there.

## Facts

- The server keeps the `id` of a profile when it is edited or pushed: rows created in February and May 2026 still have
  their `created_at` after later edits (`updated_at` November and December). A new `id` under a number is a new profile.
- A profile made without an account has an empty `id`. Such profiles are only deleted on this device, which sees it.
- A deletion this device sees (made here, or a number missing from a pulled list) already clears the accounts of that
  number: `ProfileRepository.removeStoredAccounts`, on TV `ProfileManager.removeLocalProfileData`.
- `AccountWrites` already refuses late saves of an account that signed out.

## Requirements

- **I1 Owner of a number.** The device remembers, per account, which `id` each number belongs to, in a record of its own
  that is not the list shown on screen. An empty list, a failed pull or a restart does not change it.
- **I2 A replaced profile.** A pulled list with another non-empty `id` for a number whose owner is known retires the old
  owner. A number missing from a non-empty list retires it as today. A rename, a new picture, a PIN change, the first `id`
  ever seen for a number, and an empty `id` retire nothing. On the first run after the update, the `id` in the saved
  profile list counts as the known owner.
- **I3 What goes.** For a retired number everything goes that a sign-out would remove for it, on the same platform, saved
  and in memory, and nothing of another number or of the device: accounts, keys, servers, Usenet, RPDB, MDBList with its
  snapshot, search history, PIN memory, add-ons with edits not sent yet, progress, library, choices per title. What a
  sign-out keeps (on Android the list of downloads) stays. This holds for each way a number is retired, a deletion on this
  device included. Profile 1 can be replaced as well.
- **I4 Before it shows.** The old data is gone before the new profile can be chosen or read, and before anything is
  pulled or pushed for it. The retirement is recorded first and struck off when the clearing is done: after a crash or a
  failed write it is finished at the next start, before the first read, and until then that number is neither read nor synced.
- **I5 Late work.** What was started for the old owner saves, shows and sends nothing after the retirement: pulls, pushes
  (also the branch without a server record), media-server and credential sync, clearing of the MDBList snapshot, PIN
  answers, a chosen profile that is still being prepared. Work of another profile goes on, above all the progress of a
  film that is playing in it.
- **I6 The active profile is replaced.** The app goes back to choosing a profile, as at a start; it neither stays in the
  old one's screens nor opens the new one by itself. A new PIN is asked for as usual.
- **I7 PIN.** A PIN that was accepted is only remembered, and only opens a profile, if the number still belongs to the
  profile it was typed for.

## Where it applies

| Place | Windows | Phone/tablet | TV |
|---|---|---|---|
| Pull of the profile list (start, sync, after an edit, realtime event) | yes | yes | yes, `ProfileManager.replaceAllProfiles` compares numbers only |
| Deletion on this device | yes | yes | yes |
| Profile without an account | deletion only | deletion only | deletion only |
| Choosing a profile, remembered last profile, PIN | yes | yes | yes |
| System surfaces | none | scheduled episode notifications | Watch Next and preview rows |
| Backup and restore of settings | check that a restore cannot bring back a retired number's data | same | same |
| iOS | source-set consistency only, not built | | |

## Not wanted

No storage keys with the `id` in them: that would mean moving every store of every installation. No new screens or
settings. No clearing on an uncertain answer.

## Plan

One outcome per app. Windows and phone share `commonMain`, so they are one piece of work: core and stores first, then the
late work (I5 to I7). TV has its own code and follows the same rules. Each app needs one full test run, then its audit.

Checks: a table test over the rule (same id, other id, missing, empty list, empty id, first id, another account); delete
and reuse with and without a pull in between, and with an empty pull and a restart in between; a crash between recording
and clearing; an inventory test that fails when a store keyed by a profile number is not covered by I3; one late job each
for media servers, credentials, PIN, MDBList snapshot and a prepared selection; playback in another profile keeps saving;
two profile lists that arrive in the wrong order: the newer one first, then the older one, which must not retire the new owner.

**Review focus:** no live profile is ever cleared (first run after the update, renames, offline start, sign-in to another
account, an old server answer after a newer one); a replaced profile 1; the active profile replaced during playback.
