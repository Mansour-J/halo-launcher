# Halo

A quiet home screen for Android TV and Google TV. What you were watching in Plex sits in a carousel, and your apps sit
in a dock below. Nothing on screen moves while you aren't using it.

![Halo on a Google TV Streamer 4K](docs/screenshots/tv-home.jpg)

**[Try it in your browser →](https://mansour-j.github.io/halo-launcher/)** (made-up titles; arrow keys and Enter)

The screenshots on this page come from a real TV, a Google TV Streamer 4K, running Halo with its demo titles. The
titles and their artwork are made up and drawn by [`tools/build_demo.py`](tools/build_demo.py).

## What it does

- **Continue Watching from your own Plex server**: poster, progress, time left, and the details of each title.
  OK resumes it in Plex at the minute you stopped. If Plex wasn't running and can't find the server in time, Halo
  presses Plex's Retry for you.
- **A dock of apps** you choose, and the remote's app buttons (YouTube, Netflix, the star on the Google TV remote)
  opening the apps you choose.
- **When the server is off**, the last list stays, greyed, and OK explains instead of failing. With no list at all,
  the apps fill the carousel. Halo goes live again by itself when the server is back.
- **Light on the TV**: a steady 60 fps while you move around (measured on the Google TV Streamer 4K), and while
  nobody touches the remote Halo draws nothing at all, apart from the clock once a minute.
- **Private**: no account, no analytics, no internet. Halo talks only to the feed on your own network, and your Plex
  token never reaches the TV.

| Moving through titles | The dock | Server off |
|---|---|---|
| ![Carousel](docs/screenshots/tv-carousel.jpg) | ![Dock](docs/screenshots/tv-dock.jpg) | ![Offline](docs/screenshots/tv-offline.jpg) |

## How it fits together

```
 TV: Halo (this app)  ──LAN, HTTP──▶  feed/halo_feed.py  ──▶  Plex Media Server
   list, posters, progress           on the Plex computer      token stays here
```

The **feed** is one Python file, standard library only, that runs on the computer with Plex Media Server. It asks Plex
for Continue Watching and hands the TV the list and resized artwork. It answers only your own network, and only GET.
It keeps the token on that computer and never changes anything in Plex.

**Halo** is a plain-Java Android app with no libraries, for Android 9 (API 28) and later. A small accessibility
service, "Halo remote buttons", sends the Home button to Halo and opens apps for the remote's app buttons. That way
Google TV's own launcher can stay installed and enabled, which its voice search needs.

## Set it up

You need:
- the TV, with **Developer options → USB debugging** (or Network debugging) on;
- the computer that runs Plex Media Server, with **Python 3.8+**;
- to build the app: **JDK 17** and the **Android SDK** (platform 34), for example from Android Studio.

**1. Start the feed** on the Plex computer and check it sees your list:

```bash
python feed/halo_feed.py --check      # "8 items from <your server>" and the titles
python feed/halo_feed.py              # serve it on port 7791; keep it running
```

It finds the server's token where Plex keeps it: the registry on Windows, `Preferences.xml` on macOS and Linux. For
Plex in Docker, set `PLEX_TOKEN` or point `PLEX_PREFERENCES` at the container's `Preferences.xml`. Other settings, as
environment variables: `PLEX_URL` (default `http://127.0.0.1:32400`), `HALO_PORT` (7791), and `HALO_ALLOW`, the
networks that may ask (default: this computer and private networks). On Windows, let Python through the firewall for
private networks. To start it with the computer, use a Task Scheduler task "at log on", a systemd service or a
launchd agent.

**2. Tell Halo where the feed is.** In `local.properties` at the top of this folder (Android Studio creates it; it
is not committed), add the Plex computer's address on your network:

```properties
halo.feed=http://192.168.1.10:7791
```

**3. Choose your apps** in [`app/src/main/res/values/config.xml`](app/src/main/res/values/config.xml): the dock (package, name, colour),
the remote's app buttons (key code, package), and the TV's own launcher.

**4. Build:**

```bash
./gradlew assembleRelease             # Windows: gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. It's signed with your own debug key, so later builds install over it.

**5. Install it** and switch the remote-button helper on (`adb` from the Android SDK's platform-tools):

```bash
python tools/tv_setup.py install 192.168.1.60     # your TV's address
```

Then press Home on the remote. If the TV asks which app to use for Home, choose Halo. `tv_setup.py status`
shows where things stand. `tv_setup.py off` switches the helper off, so Home goes back to the TV's own screen.
`tv_setup.py remove` uninstalls Halo. The script never disables or removes anything else, and it leaves the TV's
other accessibility services alone.

**Try it without Plex:** `python feed/halo_feed.py --demo` serves the made-up titles from `docs/demo/` to the TV.

## Notes

- **Tested on** a Google TV Streamer 4K (Android TV 14). Other Android TV and Google TV devices should work. On a
  TV whose launcher isn't Google's, set `stock_home` in `config.xml` to that launcher's package, or leave it empty.
  If you try Halo on another TV, an issue saying how it went is welcome.
- **The accessibility service** watches key presses: Home, and the app buttons you set in `config.xml`. It also
  notices when the TV's own home screen opens, so it can bring Halo back. It reads what is on screen only in Plex, and
  only for 25 seconds after Halo resumes a title, to find and press Plex's Retry. It stores and sends nothing.
- **Permissions:** `INTERNET`, used only to reach the feed on your network.
- **The web demo** is `docs/index.html`, built from `site/template.html` by `tools/build_demo.py` (needs Pillow).
  GitHub Pages serves `docs/`.

## Credits

The remote-button helper is adapted from the launcher in [cleanyourtv](https://github.com/Gathin23/cleanyourtv)
(MIT, © 2026 Gathin; [`licenses/cleanyourtv-MIT.txt`](licenses/cleanyourtv-MIT.txt)), whose README also explains how to
clean up an Android TV. The typefaces are
[Sora](https://github.com/sora-xor/sora-font) and [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono), under
the SIL Open Font License ([`licenses/`](licenses/)).

Halo is an independent project, not affiliated with Plex, Google or YouTube. Their names appear only to say what Halo
works with.

## License

MIT: see [LICENSE](LICENSE).
