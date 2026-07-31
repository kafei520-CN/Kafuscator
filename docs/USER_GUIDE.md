# Kafuscator 使用说明

Kafuscator 是一个 Java JAR 混淆工具。它可以混淆类名、方法名、字段名、包名，支持字符串加密，也对 Minecraft Mod、Mixin、ServiceLoader、外部 API 回调等常见场景做了保护。

当前版本：1.2.0

## 适合用来做什么

- 混淆普通 Java 程序或库
- 混淆 Minecraft Mod
- 混淆带 Mixin 的 Mod
- 同时混淆多个互相依赖的 JAR
- 生成 mapping 文件，方便自己排查问题

不建议用它反复混淆同一个已经混淆过的 JAR。排查问题时，请始终从原始 JAR 重新混淆。

## 打开程序

如果你拿到的是打包后的文件夹，直接双击：

```text
Kafuscator.exe
```

也可以双击：

```text
Open-Kafuscator.bat
```

程序自带 Java 运行环境，不需要另外安装 Java。

## 图形界面使用流程

1. 选择输入 JAR。
2. 选择输出 JAR。
3. 确认 mapping 文件位置。
4. 按需要勾选混淆选项。
5. 点击开始混淆。
6. 混淆完成后，把输出 JAR 放到你的程序或游戏环境中测试。

窗口支持拖入这些文件：

```text
.jar
.jar.disabled
.map
.map.txt
.txt
```

## 推荐默认选项

普通 Java JAR 可以先使用默认选项：

- 混淆类名：开启
- 混淆字段和方法：开启
- 加密字符串：开启
- 移除调试信息：开启
- 混淆包名：按需要开启
- 命名风格：乱码名更难读，ASCII 名兼容性更好

如果程序用了大量反射、框架约定、配置文件类名，建议先保守一点，必要时添加保留规则。

## Minecraft Mod 推荐配置

混淆 Minecraft Mod 时，建议开启：

- 混淆类名
- 混淆字段和方法
- 加密字符串
- 混淆包名
- Mixin 保守规则
- 外部保守规则

如果 Mod 带 Mixin，优先稳定，不要追求把 Mixin 类也深度混淆。

## Mixin 保守规则是什么

Mixin 对类名、方法名、字段名、注解字符串、JSON 配置和 refmap 都很敏感。过度混淆很容易导致游戏启动失败。

开启 Mixin 保守规则后，Kafuscator 会优先保护这些内容：

- `mixins*.json`
- `*.mixins.json`
- refmap 文件
- Mixin 类
- Mixin 插件类
- Mixin 目标类
- `@Inject`、`@At`、`@Accessor`、`@Invoker` 等 selector 引用
- MixinExtras 相关类

结果是：Mixin 相关区域混淆会明显减少，但启动成功率更高。

简单理解：

```text
Mixin 保守规则 = 少混 Mixin，优先不炸
```

## 外部保守规则是什么

很多 Mod 会继承 Minecraft、NeoForge、Fabric、Sodium、Iris 里的类，或者实现它们的接口。这些方法名经常是外部框架在运行时调用的，不能随便改。

开启外部保守规则后，Kafuscator 会更谨慎地保留外部继承链上的虚方法，避免出现：

- 按钮点击没反应
- 界面空白
- 回调方法失效
- `NoSuchMethodError`
- `AbstractMethodError`
- Mixin 找不到目标方法

混淆 Minecraft Mod 时建议开启。

## 多个 Mod 一起混淆

如果两个 JAR 会互相引用，比如 Iris 和 Sodium，建议把它们放在同一次任务里混淆，让它们共享同一张 mapping。

命令行示例：

```powershell
Kafuscator.exe `
  -i iris.jar.disabled `
  --aux sodium.jar.disabled `
  -o iris-obf.jar `
  --map mods-obf.map.txt `
  --seed 1337 `
  --rename-packages `
  --mixin-conservative `
  --external-conservative
```

附属 JAR 的输出文件会自动生成在原文件旁边，默认文件名追加 `-obf.jar`。

## 命令行使用

混淆单个 JAR：

```powershell
Kafuscator.exe `
  -i input.jar `
  -o output-obf.jar `
  --map output-obf.map.txt `
  --seed 1337 `
  --rename-packages
```

带 Mixin 的 Mod：

```powershell
Kafuscator.exe `
  -i mod.jar.disabled `
  -o mod-obf.jar `
  --map mod-obf.map.txt `
  --seed 1337 `
  --rename-packages `
  --mixin-conservative `
  --external-conservative
```

## 参数说明

```text
-i, --input <jar>               输入 JAR
-o, --output <jar>              输出 JAR
--aux <jar>                     附属 JAR，可重复添加
--map <file>                    mapping 文件
--seed <long>                   固定随机种子
--keep <glob>                   保留类或包，可重复添加
--keep-package-prefix <pkg>     混淆包名时保留某个包名前缀
--redirect-package-prefix <a=b> 混淆包名时把包名前缀 a 改到 b
--rename-packages               混淆包名
--no-class-rename               不混淆类名
--no-member-rename              不混淆字段和方法名
--no-string-encryption          不加密字符串，也关闭高级字节码混淆
--keep-debug                    保留调试信息
--name-mode <mojibake|ascii>    命名风格：乱码名或 ASCII 名
--mixin-conservative            启用 Mixin 保守规则
--external-conservative         启用外部继承保守规则
-h, --help                      显示帮助
```

## 保留规则示例

如果某些类不能混淆，可以添加 `--keep`：

```text
com/example/api/**
com.example.Main
**/Config
**/Plugin
```

如果某些包名不能改，可以添加：

```text
--keep-package-prefix net.irisshaders.iris
```

如果想把某个包整体移动到另一个前缀：

```text
--redirect-package-prefix net.irisshaders.iris=obf.iris
```

包名前缀规则只在开启 `--rename-packages` 时生效。

## mapping 文件

mapping 文件记录了原名到混淆名的对应关系。

请保管好 mapping 文件：

- 自己排查崩溃时需要它
- 重新定位报错类和方法时需要它
- 不建议公开发布

如果 mapping 文件泄露，别人可以更容易还原混淆结果。

## 常见问题

### 游戏启动时 Mixin 报错

建议重新从原始 JAR 混淆，并开启：

```text
--mixin-conservative
--external-conservative
```

不要对已经混淆过的 JAR 再混淆一次。

### 出现 NoSuchMethodError 或 AbstractMethodError

通常是外部框架需要调用的方法名被改了。建议开启外部保守规则，或者对相关类添加 `--keep`。

### 界面能打开，但按钮、列表或回调不正常

这通常也是外部回调方法被混淆导致的。Minecraft Mod 建议开启外部保守规则。

### Mixin 类几乎没有被混淆

这是正常现象。Mixin 区域越激进，越容易启动失败。Kafuscator 会优先保证 Mixin 能被框架正确解析。

### 字符串加密后出现 VerifyError

请使用最新版重新混淆原始 JAR。如果仍然出现，把崩溃日志和 mapping 文件一起保留，用于定位具体类和方法。

## 使用注意

- 不要覆盖原始 JAR，保留一份原文件。
- 不要把 `-obf.jar` 再次当输入混淆。
- 每次正式发布建议换一个 seed。
- 修改字节码会让原 JAR 签名失效，输出 JAR 会移除签名相关文件。
- 反射、序列化、JNI、配置文件里的类名字符串、框架约定方法名都可能受混淆影响。
- 遇到运行时问题，优先尝试保守规则和 `--keep`。
