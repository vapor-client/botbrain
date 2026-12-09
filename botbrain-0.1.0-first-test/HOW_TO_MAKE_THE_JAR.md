# Making the jar

Pick whichever is easier. **Method A needs nothing installed on your computer.**

## Method A: let GitHub build it (about 5 minutes)
1. Make a free account at github.com and click **New repository** (any name, keep it Public or Private).
2. On the new repository page click **uploading an existing file**, then drag **everything inside this folder** onto the page
   (keep the folders: `src`, `brain`, `tools`, `docs`, `.github` and the loose files). Click **Commit changes**.
   *The `.github` folder holds the build recipe. If your computer hides folders starting with a dot, turn on "show hidden files".*
3. Click the **Actions** tab. A run called **build** starts by itself. Wait for the green tick (the first run takes a few minutes).
4. Click the run, scroll to **Artifacts** and download **botbrain-mod**. Unzip it: inside is your jar,
   named `botbrain-mc26.3-0.1.0.jar`. That is the file for your server's `mods` folder.
5. If you see a red cross instead, open the failed step, copy the error text and send it to me. A small fix is likely on the first
   build because this code has not been compiled against Minecraft 26.3 yet.

### Optional: a download link you can keep
On the repository page click **Releases > Create a new release**, type `v0.1.0` as the tag, and publish. The build runs again and
attaches the jar to that release automatically, so you (or friends) can download it straight from the Releases page.

## Method B: build it on your own computer
You need **Java 25** and **Gradle 9.6** installed.
- Windows: double-click `build-jar.bat`
- Mac/Linux: run `./build-jar.sh`

When it finishes, your jar is in the **jar-output** folder.

## Changing the version or name
Edit `gradle.properties`: `mod_version` is the version number in the file name. The mod's display name, description and icon are in
`src/main/resources/fabric.mod.json` and `src/main/resources/assets/botbrain/icon.png` (128x128).
