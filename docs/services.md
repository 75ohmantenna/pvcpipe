# Services

A service is a website PVCPipe can browse and play from. This guide describes
implemented extraction capabilities and their limits. Dated responses and
live checks are recorded separately in [odysee-observations.md](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/odysee-observations.md)
and [service-protocol-observations.md](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/service-protocol-observations.md).

## How a service is put together

The extractor library in `pvcpipe-extractor/` is part of the Gradle build
(see [building.md](building.md)).
[`ServiceList`](../pvcpipe-extractor/extractor/src/main/java/org/schabi/newpipe/extractor/ServiceList.java)
registers the services. Each one is a
[`StreamingService`](../pvcpipe-extractor/extractor/src/main/java/org/schabi/newpipe/extractor/StreamingService.java)
with two kinds of parts:

- Link handler factories recognize supported addresses, identify streams,
  channels or playlists, and extract their IDs.
- Extractors fetch service data and populate the models shown by the app:
  streams, channels, channel tabs, playlists, search results, suggestions,
  comments and kiosks. A kiosk is a browse page such as Trending.

A service implements only the capabilities it supports. Extractors make
requests through the downloader supplied by the app
(`DownloaderImpl`). The player (`PlayerDataSource`) and the file downloader
(`DownloadMission`) make their own requests for the media addresses the
extractors return.

## The services

| Service | ID | Media | Kiosks, default first | Playlists | Service subscription import |
| --- | --- | --- | --- | --- | --- |
| YouTube | 0 | audio, video, live | `live`, `trending_podcasts_episodes`, `trending_gaming`, `trending_movies_and_shows`, `trending_music` | yes | yes |
| SoundCloud | 1 | audio | `New & hot` | yes | yes |
| BitChute | 5 | video, live | `Trending Today`, `Trending This Week`, `Trending This Month`, `Popular`, `Suggested`, `live` | yes | no |
| Rumble | 6 | audio, video, live | `Today's Battle Leaderboard Top 50`, `Editor Picks`, `Live`, `Trending Today`, `Latest`, `Shorts` | no | no |
| Odysee | 7 | audio, video, live | `Featured`, `Trending`, `live` | yes | no |
| Kick | 8 | video, live | `Featured` | no | no |

YouTube, SoundCloud, BitChute, Rumble and Odysee have comments. All six have
search and search suggestions. Rows follow service-picker order. Kiosk names
in the table are code identifiers; `KioskTranslator` supplies localized display names.

The service picker is in the top bar. Home opens the configured main-page
tabs. Kiosks can be selected under **Settings → Content → Main page content**.
Feed, Library and Search are accessible from the browsing bar or rail.

These are implemented extractor capabilities, not a promise that every
website or every item is available on a particular network.

YouTube also has a feed extractor. The feed refresh uses it in place of
loading each channel when the dedicated feed setting
(`feed_use_dedicated_fetch_method_key`) is on. The other services have none,
so a refresh loads channel metadata and the stream tabs selected by the feed
tab preferences. This may include multiple tabs; it is separate from which
tabs are visible on the channel screen (`ChannelTabHelper`).

PVCPipe has no service sign-in and cannot follow accounts, vote or post on a
service. Local subscriptions do not change a service account. Subscriptions,
saved playlists, history and queues are stored locally
(see [library-data.md](library-data.md)). Optional Odysee count lookups register
an anonymous visitor token; see [Odysee](#odysee).

`DownloaderImpl` translates HTTP 429 to `ReCaptchaException` only when the
**final response URL** passes `ErrorInfo.isCaptchaSupportedUrl`. The shared
YouTube/Google host allowlist also controls whether `solvableCaptchaUrl` offers
the challenge screen. Other services receive the intact status, headers and
body so their extractor can classify the response. YouTube cookies remain
YouTube-only. Kick reports ordinary 429 as rate limiting and ordinary 403 as
refusal; explicit security-challenge headers/HTML remain challenge errors.
Neither classification bypasses a challenge or adds retries.

"Hide paid content videos" in the PVCPipe settings sets a switch in the
extractor for YouTube, Rumble, Odysee and Kick (`PvcExtractorSettings`). When
enabled, their lists omit content identified as requiring membership or payment.

Online video lists, grids, cards and compact related-video rows show a purple **PAID**
thumbnail badge when the extractor reports membership or payment restrictions.
The badge replaces the duration or live label, following PipePipe's presentation,
and hides watched progress. It does not grant access to restricted videos.
Unknown availability gets no paid badge. Local history, saved playlists and feed
rows do not persist availability, so this badge applies to online results only.

## Opening a shared link

The Android link filters and the extractor answer different questions. For
example, the manifest accepts a Kick categories URL, then the extractor
rejects it as a playback or browsing destination. A bare Odysee claim name
can be opened from a plain-text share even when Android does not offer
PVCPipe for that address as a web link. A valid route carries the original
URL, including clip filters and explicit timestamps, into the activity.

The offline [exported link corpus](../app/src/test/resources/routing/exported-links.tsv)
lists each input, Android action, manifest match, service ID and expected
destination. All 87 classifications match both the retained 0.2.8 and 0.3.1
extractors. The cases include the declared Invidious hosts, legacy custom
schemes, unsupported paths and a lookalike host. The host and emulator
checks share this file.

## Search filters

A service declares its search filters in a class that extends
`BaseSearchFilters`: content filters, such as videos or channels, and for each
content filter the sort filters that go with it. Every filter item has an id
that is unique within its service, and the groups list items in the order the
app shows them.

| Service | Content filters |
| --- | --- |
| YouTube | all, videos, channels, playlists, and for YouTube Music songs, videos, albums, playlists, artists |
| SoundCloud | all, tracks, users, playlists |
| BitChute | videos, channels |
| Rumble | videos, channels |
| Odysee | all, videos, tracks, channels |
| Kick | all, live, channels |

Rumble, SoundCloud and Odysee build the sort part of a search address with
`QuerySortFilterItem`. When changing a filter class, check the displayed order
and the exact address or request the search produces. The filter tests, such
as `RumbleFiltersTest` and `OdyseeFiltersTest`, pin both.

## YouTube

YouTube's general Trending kiosk is retired; live and category feeds remain.
Settings migration 9 → 10 removes dedicated general-Trending tabs, preserving
other tabs and restoring defaults only when none remain.
`YoutubeStreamExtractor` tries Android, an embedded-web fallback for age
restriction, visionOS, and optionally iOS. The app supplies proof tokens only
through the web-client provider; see [playback.md](playback.md#youtube-proof-tokens).
A `login_required` response mentioning a bot becomes `SignInConfirmNotBotException`.
Once a player response supplies usable media, failures preparing or fetching the
`next` watch-metadata request are recorded with the stream's optional extraction
errors. The title and any other metadata already available from the player
response can still be used for playback. Cancellation stops extraction.

### Player JavaScript compatibility

Offline tests cover signature output and throttling-function shapes, including
array-selected names, selected-function evaluation, URL encoding and cache
concurrency. The transform rewrites only the first nonempty `n` query value.
Player cache generations isolate in-flight evaluations from explicit clears.

The stored January 2026 player `c9168c90` has a verified signature output and
timestamp. For the same player, the throttling-name matcher selected an
unrelated URL helper and left the tested `n` unchanged. Correct throttling for
that player remains an open compatibility issue and requires a verified
input/output pair for regression coverage.
[Recorded investigation](https://github.com/75ohmantenna/pvcpipe/blob/e7cb3f6b25b55cc47b2b409e9b2f621fe9e311bb/docs/services.md#javascript-compatibility-regression-coverage--2026-11-13)

## SoundCloud

SoundCloud is audio only. Client-ID discovery tries the mobile runtime config
then desktop scripts; a mobile socket timeout permits fallback, other interrupted
I/O stops it. Desktop discovery can continue past a failed script response and
accepts successful partial responses. The result is cached in memory. Response
parsers in the shared API helpers preserve HTTP failures before parsing their
bodies. Account import reads public follows.
API-ID extraction accepts track prefixes; non-track API resources and lookalike
hosts are rejected before downloader access. Web/short links can require widget
resolution. Read [the soundcloud implementation](../pvcpipe-extractor/extractor/src/main/java/org/schabi/newpipe/extractor/services/soundcloud/linkHandler/) before changing URL acceptance.

## BitChute

- Links: video, embed, torrent, channel and public playlist addresses on
  `bitchute.com`, `www.bitchute.com` and `old.bitchute.com`. Public playlists
  use `/playlist/<id>/` or `/video/playlist?playlistId=<id>`; the extractor
  accepts 12-character ids made of letters, digits, `_` and `-`. Android
  link handling includes `/playlist/` and `/video/`.
- A video comes as one stream, progressive or HLS, whichever the site gives.
  Livestreams use the HLS source from the embed page; the media API can return
  a placeholder MP4 for those. There are no separate audio tracks or subtitles.
- The Live kiosk lists the site's current livestream snapshot. Live cards have
  no fixed duration and may have no publication date.
- Public playlist links open with their description, owner name and ordered
  videos. Pagination advances by the number of returned rows, including
  deleted entries, because the server may adjust the requested page size.
  Empty pages or a reached total end pagination. Private or restricted
  playlists are unavailable. Playlist owners are profiles, so their names
  are not linked to unrelated channel subscriptions.
- A channel has one tab, Videos.
- The player and the downloader send a Firefox user agent to BitChute's
  `seed` media hosts, which close connections from the default one
  (`DownloaderImpl.getMediaUserAgent`).
- Nothing in the app answers a challenge page from BitChute.

## Rumble

- Links: watch, embed and Shorts addresses, and channel addresses under `/c/`
  and `/user/`.
- App HTTP requests use the official Android TV identity
  `Rumble-AndroidTV/2.11.0.10198 (<model>; Android <release> <SDK>) okhttp/5.1.0`
  for HTTPS `rumble.com`, its dot-delimited subdomains, and exactly
  `hugh.cdn.rumble.cloud`. Other hosts and HTTP retain their existing policy.
  The version identifies the emulated client, not PVCPipe. Each constructed
  request selects its identity; automatic redirects can retain the initial UA,
  so this is not per-hop identity confinement or a general Cloudflare solution.
  It adds no credentials, cookies or tracking parameters and does not establish
  which identity the optional challenge WebView uses.
- API responses distinguish explicit errors and malformed envelopes from valid
  empty lists. Explicit challenge headers or paired challenge markers in the
  first 8 KiB also fail on HTTP 200; ordinary refusals remain ordinary failures.
- Full slugged watch links and canonical Shorts links resolve through public
  `media.details`; numeric IDs are converted to internal embed IDs, never
  inferred from public permalink IDs. Normal playback retains `embedJS/u3`
  and response-provided media URLs. Direct embeds do not require details.
  Successful resolution exposes a validated full public URL for new saved
  entries. Shorts use details-backed MP4 sources and a Shorts-feed related list,
  without requiring watch HTML; recommendation ranking equivalence is unproved.
- Cold legacy bare watch links still need the existing HTML embed lookup and
  can fail on a refusal or challenge. Existing saved rows are not rewritten:
  full-URL and legacy-bare rows can coexist because storage identity is
  `(service_id, url)`. This does not universally repair old bookmarks.
- Video searches with unrestricted upload dates, ordinary creator searches and
  Live use public API 8 listings. Shorts keeps API 7. Continuations advance by
  raw returned entries, including filtered/unreadable rows, not the requested
  limit or visible count. Video search and Shorts honor required `has_more`;
  creator search and Live stop on an empty raw page. Creator search never emits
  an offset above its observed 10000 search-depth bound; this is not a claim of
  exhaustive creator enumeration.
- Date-restricted searches and stale creator searches with non-default filters
  still use their existing HTML requests. The leaderboard, Editor Picks,
  Latest and Trending Today kiosks also retain HTML and can fail on challenges.
  Their ranking, time-window and completeness equivalence to other API feeds
  is unproved; a refusal is not an empty list.
- Videos retain progressive files, HLS renditions and available audio. Explicit
  `availability=premium` without `has_access_to_premium=true` is denied; an
  access flag of false alone is not a restriction on ordinary public content.
  Listings mark/filter explicit premium availability, not private/unlisted
  visibility. Unknown restrictions remain unknown. No paid/account gate is bypassed.
- Comments share the media resolver for watch, embed and Shorts inputs, but keep
  the legacy `comment.list` HTML/CSS response and DOM mapper. Malformed/API-error
  pages fail and clear prior comment/image state; only a structurally valid
  no-list envelope indicates disabled comments. An empty list stays enabled.
  Fifteen-item pages and nested replies retain their response bodies. Reply
  counts describe the available nested records, not guaranteed complete server
  threads; complete pinned/owner/deleted/reply parity for the candidate JSON
  comments API remains unproved, so no partial JSON fallback is used.
- Creator metadata uses validated typed IDs from listings or one exact-type,
  exact-slug search page before `video_collection.meta`. An exact-search miss
  retains the HTML/About path; it does not prove the creator is absent. API
  errors remain failures. Public IDs stay `c/<slug>` and `user/<slug>`.
- A channel has Videos and Livestreams tabs, still fetched through their existing
  HTML paths. Their API filtering equivalence is unproved; challenged tabs
  remain an explicit reliability limit. There is no Shorts tab.
- "Handle Rumble Cloudflare challenge" adds `PvcCfChallenge403Interceptor`.
  It reports a retry-needed error for a recognized 403 challenge when the
  original and redirected requests are GETs on Rumble hosts. Detection uses
  the `cf-mitigated: challenge` header or both `challenge-platform` and
  `Just a moment` in the first 8 KiB. Ordinary refusals and POST requests
  keep their original response.
- With interactive verification enabled, the detail error panel and the
  share router's challenged **Download** dialog can open an in-app WebView
  from an explicit tap. Top-level pages stay on HTTPS Rumble hosts on the
  standard port. The verification widget can load HTTPS subresources from
  `challenges.cloudflare.com`. **Retry** reissues the request, including the
  original **Download** choice in the share router. Live verification followed
  by successful extraction still needs a device check.

Creator continuations carry the preceding page's visible creator identities.
A fully readable page with the same identity set stops pagination. Partial
overlap continues using the raw-row offset. The
[recorded HTTP sample](https://github.com/75ohmantenna/pvcpipe/blob/e7cb3f6b25b55cc47b2b409e9b2f621fe9e311bb/docs/services.md#2026-11-03-rebuilt-extractor-follow-up)
shows the repeated-page response that motivated this check.

## Odysee

`OdyseeApi` and the service's extractors use LBRY claims and Odysee endpoints;
channel and stream URLs, listing results and playable media are distinct data.
The implementation handles canonical/share addresses and resolves a claim before
playback. A successful listing or resolve does not guarantee playable content.

Live media and ordinary file media use different host paths. Stream selection,
redirects, range handling and host-specific headers remain defined by the
extractor/downloader rather than inferred from a web page. Paid/member content
can be marked or filtered; metadata does not grant access. Optional viewer/follower
count lookups register an anonymous visitor token, so local subscriptions should
not be described as having no service-side requests. Counts can be unavailable.

`DownloaderImpl.getMediaReferer` supplies Odysee's website referrer for
`odysee.live` and `odycdn.com`, including their subdomains, not arbitrary hosts.

Read [the odysee implementation](../pvcpipe-extractor/extractor/src/main/java/org/schabi/newpipe/extractor/services/odysee/) for URL forms, claim/channel identity, pagination,
visibility/count handling and media-host selection. The [baseline service guide](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/services.md#odysee)
and [dated host observations](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/odysee-observations.md) preserve the detailed
protocol findings; they do not establish current live availability.

## Kick

Kick supports account-free public live broadcasts, retained VODs and clips,
All/Live/Channels search, channel suggestions, localized Featured discovery,
related items and local subscriptions. Channels have Videos, Livestreams and
Clips tabs. Videos/Live and search do not invent pagination. Clips use the
server's opaque `cursor`; Featured uses `pagination.next_cursor` as **`after`**,
not `page` or `cursor`. Continuation pages are scoped to the exact channel/filter
or localized discovery URL and rebuilt internally before requests. Consumed cursor
history travels with each page so cycles also stop when the app or queue creates
a fresh extractor for the next request.

Plain channel links open the current broadcast. Channel `/videos`, `/about` and
`/clips` collections open the channel; subscriptions always retain `/videos`.
Clips accept both `/<slug>/clips/<clip_id>` and `/<slug>?clip=<clip_id>`, preserving
clip-ID case in the canonical path URL. Ambiguous/duplicate/conflicting selectors
and clip selectors on recording/item paths are rejected, not treated as live.
Channel-scoped VOD links and older `/video/{uuid}` links remain supported, with
legacy fallback only for 404. Nonnegative VOD `t` offsets are read before
canonicalization; invalid offsets become zero and live playback ignores them.

Clips have Views/Upload date and day/week/month/all-time controls above the list,
including empty/error results. Choices belong to the tab handler's explicit
`?sort=...&range=...` URL, survive handler/queue reconstruction, and are not global
defaults. An initial external Clips collection selects its actual visible tab
with those filters; explicitly hidden tabs remain hidden. Feeds use date/all,
independent of transient browsing choices. Explicit saved tab/feed sets remain
authoritative; absent sets enable recognized tabs.

Broadcast-specific `?live=<epoch-seconds>` identities prevent an old feed/history
entry from becoming a different broadcast. An ongoing VOD can use fresh live
playback only when its normalized start identity matches the current broadcast;
missing identity is a parsing error and ended/mismatched broadcasts are unavailable.
UUIDs and legacy numeric livestream IDs are not compared for ownership.

Native Kick HLS video loads the original master while selecting the requested
video rendition and compatible audio/subtitle groups. High-frame-rate qualities
remain distinct, such as `720p` and `720p60`. Native HLS captions are not progressive
VTT sidecars. Audio mode uses a genuine audio rendition when provided; a muxed
fallback does not imply audio-only transfer savings. Missing selected video/audio
renditions remain playback errors. A selected caption's HTTP failure can report a
Media3 load-error event while video and audio continue; this does not promise
caption error feedback in the app UI. External players/downloads retain actual media
playlist URLs; direct MP4 clips never fetch their media as playlist text.
Video-only HLS and live/ongoing streams are rejected before download destination
effects. M4A-labeled AAC HLS audio uses the download remux path; other HLS audio codecs
and HLS subtitles remain excluded. Receiver caption selection
is not newly promised; the main player remains the only cast playback-control panel.

Thumbnails retain actual deduplicated candidates and filename-derived dimensions,
not inaccurate srcset descriptors. Channel biography/ownership remains authoritative,
including clips created by another user. Category, tags, language, counts and
membership availability are exposed when supplied. Subscriber-only clips,
recordings and broadcasts raise a paid-content error before media access.
Explicit restrictions in either status or privacy metadata take precedence over
public aliases and retained media URLs. Related failures are optional `StreamInfo`
errors rather than media-fetch failures or silently empty successes. Source caches remain limited
to one minute; hidden or unknown live viewer counts are not invented.

Playlists, comments, live chat, account management and account-follows import are
not implemented. Playback has no Pusher/Centrifugo dependency. See
[the Kick implementation](../pvcpipe-extractor/extractor/src/main/java/org/schabi/newpipe/extractor/services/kick/)
and the [dated protocol record](https://github.com/75ohmantenna/pvcpipe/blob/d9f00de9f26353e0f0d6a4bf68c2a4c2f5a678d2/docs/service-protocol-observations.md#kick-follow-up--2026-10-18).
Earlier transport observations do not verify newer code or real receivers.

The [recorded public extraction and emulator checks](https://github.com/75ohmantenna/pvcpipe/blob/e7cb3f6b25b55cc47b2b409e9b2f621fe9e311bb/docs/services.md#public-extraction-follow-up--2026-10-30)
identify the fixtures, environments and coverage for that build.

## Removed services

media.ccc.de, PeerTube and Bandcamp were removed from the extractor and app.
Their service IDs, 2, 3 and 4, remain retired: database rows, backups and saved
main-page tabs use these persistent identifiers. Assign new services the next
unused ID. IDs are not contiguous; use `NewPipe.getService(id)` or
`Menu.findItem(id)`, never a position in `ServiceList.all()`.

Settings migration 8 to 9 (`SettingMigrations`) drops main-page tabs that
show a kiosk, channel or playlist of a removed service, deletes the PeerTube
instance preferences and the saved search presets of the three services, and
clears the selected service if it was a removed one. It tells the user once
if a tab went or the selected service changed.

Database rows with retired IDs remain stored.

- Subscriptions, history entries, playlist entries and bookmarked playlists
  stay listed. Subscription headings identify the unavailable ID. Opening one shows
  "PVCPipe does not support this content yet", because `NewPipe.getService`
  throws `ContentNotSupportedException` for an id without a service.
- A feed refresh leaves such subscriptions out (`FeedLoadManager`), so they
  are not reported as errors on every refresh.
- The channel and playlist pickers for main-page tabs do not offer them.
- A subscription import leaves out channels of services the app does not have
  and reports the number skipped.

Use `ServiceHelper.hasService` when checking whether a stored service ID is
currently supported.

## Adding or changing a service

- Give a new service the next unused ID in `ServiceList` and append it to
  the registration list.
- On the app side, add themes in `styles_services.xml`, colors in
  `colors_services.xml`, an icon in
  `PvcServiceHelper`, a link filter in `AndroidManifest.xml`, and names for
  any new kiosk in `KioskTranslator`.
- Themes resolved by `ThemeHelper` through `getIdentifier` need an explicit
  [resource keep file](https://developer.android.com/topic/performance/app-optimization/customize-which-resources-to-keep)
  under `res/raw/`, with `tools:keep` on its root `<resources>` element.
  Add the service's three themes to `pvcpipe_theme_keep.xml` with normalized R
  names such as `@style/LightTheme_Kick`, not the dotted XML style names.
  `tools:keep` on an individual style has no effect. `ServiceThemeKeepTest`
  fails if a service's theme is missing from either file. Inspect the shrunk
  APK's resource table: a working debug theme does not prove release retention.
- Tests are in
  `pvcpipe-extractor/extractor/src/test/java/org/schabi/newpipe/extractor/services/`,
  one directory per service. Tests tagged `offline` run in `make ci` with the mock
  downloader. The regular `test` task can contact live websites.

```sh
./gradlew :pvcpipe-extractor:extractor:forkCiTest
./gradlew :pvcpipe-extractor:extractor:forkCiTest --tests '*services.kick*'
```

See [extractor test commands](building.md#tests) for downloader selection.
