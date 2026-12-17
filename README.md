# BaseHunter

BaseHunter is an addon for [Meteor Client](https://meteorclient.com/) on Fabric. It adds combat, movement, utility, and world-information modules.

> **Notice:** Some modules automate combat or provide information not normally visible in-game. Use the addon only where permitted, and follow each server's rules.

## Requirements

- Minecraft **1.21.11**
- Java **21**
- Fabric Loader
- Meteor Client for Minecraft 1.21.11

## Modules

Modules are disabled by default and can be enabled individually in Meteor Client.

| Area | Modules |
| --- | --- |
| Combat | Aim Assist, Anchor Aura Plus, Auto Dodge, Auto Pearl, Auto Totem Plus, Combat Coordinator, Crystal Aura Plus, Elytra Mace Auto, Hit Crystal, Hole Fill Plus, Kill Aura Plus, Mace Combo, Shield Breaker, Surround Plus, Trap Plus, W-Tap, Wind Mace |
| Movement and utility | Auto Dig, Scaffold Plus, Sprint Plus, Step Plus |
| ESP and discovery | Amethyst ESP, Base Chunk Finder, Buried Treasure Finder, Deepslate Orientation ESP, Player Traffic, Sound ESP |

## Build

Use Java 21 and the included Gradle wrapper:

```bash
./gradlew build
```

On Windows:

```bat
gradlew.bat build
```

The addon JAR is written to `build/libs/`. GitHub Actions also builds pushes and pull requests; successful runs provide a temporary JAR artifact.

## Install

1. Install Fabric Loader and Meteor Client for Minecraft 1.21.11.
2. Copy the BaseHunter JAR into the Minecraft `mods` folder alongside Meteor Client.
3. Start the game and enable the desired modules in Meteor Client.

## License

BaseHunter is released under [CC0 1.0 Universal](LICENSE).

---

# BaseHunter (日本語)

BaseHunterはFabric版Minecraft向けの[Meteor Client](https://meteorclient.com/)アドオンです。戦闘、移動、便利機能、ワールド情報表示の各モジュールを追加します。

> **注意:** 一部のモジュールは戦闘を自動化したり、通常は見えない情報を表示したりします。使用するサーバーのルールを確認し、許可された環境でのみ使用してください。

## 必要環境

- Minecraft **1.21.11**
- Java **21**
- Fabric Loader
- Minecraft 1.21.11対応のMeteor Client

## ビルド

Java 21を用意し、リポジトリ内のGradle Wrapperを実行してください。

```bash
./gradlew build
```

Windowsでは`gradlew.bat build`を実行します。生成されたJARは`build/libs/`に出力されます。GitHub Actionsでもpushとpull requestごとにビルドし、成功した実行から一時的なJARをダウンロードできます。

## インストール

1. Fabric LoaderとMeteor Clientを導入します。
2. BaseHunterのJARをMeteor Clientと一緒にMinecraftの`mods`フォルダーへ入れます。
3. ゲーム内でMeteor Clientを開き、使いたいモジュールを個別に有効化します。

## ライセンス

BaseHunterは[CC0 1.0 Universal](LICENSE)で公開しています。
