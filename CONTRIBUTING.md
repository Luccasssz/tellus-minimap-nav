# 参与贡献 / Contributing

## 反馈

请在 [GitHub Issues](https://github.com/njojjaa/tellus-minimap/issues) 中提供：

- Tellus Minimap、Minecraft、加载器和 Fabric API 版本
- 可稳定复现问题的步骤
- 预期行为与实际行为

请勿提交 API 密钥、访问令牌、账号信息、私人服务器地址或其他敏感内容。安全问题请按 [SECURITY.md](SECURITY.md) 私下报告。

## 代码

- 使用 JDK 25 运行 Gradle，并准备 Java 17、21、25 工具链。
- 构建命令：`./gradlew buildMatrix`
- 保持改动范围清晰，不提交日志、缓存、构建输出或密钥。
- 在提交说明中写清行为变化与验证结果。

## English

For bug reports, include the Tellus Minimap, Minecraft, loader, and Fabric API versions; reproducible steps; and expected versus actual behavior. Never submit API keys, tokens, account details, private server addresses, or other sensitive data. Report security issues privately as described in [SECURITY.md](SECURITY.md).

Use JDK 25 to run Gradle with the Java 17, 21, and 25 toolchains available. Build with `./gradlew buildMatrix`. Keep changes focused and do not commit logs, caches, build output, or credentials.
