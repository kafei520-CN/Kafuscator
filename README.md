# Kafuscator

Kafuscator is a Java JAR obfuscator with compatibility protections for Minecraft/NeoForge mods, Mixin, Kotlin metadata, ServiceLoader, external callbacks, and nested JARs.

The end-user guide is maintained at [docs/USER_GUIDE.md](docs/USER_GUIDE.md). Release packages include that guide as `README.md` alongside the application.

## Development Requirements

- Windows PowerShell 5.1 or later
- JDK 21 with `javac`, `jar`, `java`, and `jpackage`
- Internet access for the first ASM dependency download

Set `JAVA_HOME` to the JDK installation when the tools are not already on `PATH`.

## Build And Test

```powershell
.\build.ps1
.\test.ps1
```

`build.ps1` downloads missing ASM dependencies to `lib/`, compiles the application, and creates `build/kafuscator.jar`.

`test.ps1` runs the complete regression suite. It covers ordinary Java code, Mixin/refmap handling, bridge compatibility, ServiceLoader, lambda linkage, external inheritance, nested JARs, and output archive contract verification.

Run the development GUI with:

```powershell
.\open-gui.ps1
```

## Release Packaging

```powershell
.\package.ps1
```

This produces a Windows app image and ZIP archive under `dist/`. The app image contains:

- `Kafuscator.exe` and `Open-Kafuscator.bat`
- A bundled Java runtime
- The end-user `README.md`
- `LICENSE` containing GPLv3

Generated `build/`, `dist/`, and downloaded `lib/` content is ignored by Git.

## Architecture

The application source is in `src/main/java/dev/mckafei/obf/`.

- `CliOptions`, `ObfuscatorConfig`, and `ObfuscationProfile` define input and profile behavior.
- `JarObfuscator` coordinates archive analysis, mapping, transformation, and output writing.
- `ClassInfo`, `MappingBuilder`, and `MappingPlan` build global class and member mappings.
- `LinkageContractAnalyzer` and `OutputContractVerifier` protect and validate Lambda, virtual dispatch, nested-JAR ABI, Mixin, and ServiceLoader contracts.
- `TransformRiskModel` and the bytecode visitors apply transformations according to the class and method risk levels.

Annotations are intentionally preserved as literals. Do not add transformations that rewrite annotation values or Mixin selector strings without a dedicated compatibility proof and regression coverage.

## Profiles

- `compat-strong`: supported release profile for mod compatibility. It enables strong safe transformations and enforces linkage contracts.
- `aggressive`: experimental profile for deeper transformations on eligible code only.
- `custom`: direct CLI or GUI configuration. Contract verification defaults to reporting.

For production Minecraft mods, use `compat-strong` and test the complete mod set from original JAR inputs. Do not use an already obfuscated JAR as the next input.

## Contribution Rules

- Keep transformations narrow and add a regression for each compatibility failure.
- Run `build.ps1`, `test.ps1`, and `git diff --check` before opening a pull request.
- Do not commit generated archives, dependency downloads, mapping files, or local game/mod files.
- Keep Mixin, reflection, external ABI, bridge, Kotlin, and nested-JAR behavior conservative unless verification covers the exact contract.

## License

Copyright (C) 2026 mckafei.

Kafuscator is licensed under the GNU General Public License v3.0 only. See [LICENSE](LICENSE).
