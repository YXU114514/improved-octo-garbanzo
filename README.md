# 随笔账本
这是一个简单的记账的app，但是绝对够用；
1.支持实时监测支付宝和微信付款，检测到后会有横幅通知，点击即可快捷记账（自动填充数额，但是要用户自己选备注）
2.统计日账单，周账单，月账单便于查询
3.有“预算”功能，可以自己分配各项消费的预算，并且可以查看预算情况
4.退款我原本打算做，但是做的时候发现有点小复杂，你们如果要加的话可以直接给ai，ai做这个应该不复杂，或者多点点star，过50stars我就做一下qwq
5.我之前做过主题功能而且效果很不错，但是害怕侵权就删了，如果想要定制主题，可以联系我定制，价格透明（25元一套），非知名ip的话要你们自己准备素材。
# 使用方法
安装：安卓手机下载 APK，安装后进「记账设置」，开启通知使用权和记账提醒。
记账：收到微信或支付宝的付款通知后，账本自动记金额。点提醒填备注，也可以在「待备注」里补填。
看账：去「预算和统计」设预算、看日周月收支。漏记就点「记一笔」
## 构建

用 Android Studio 打开含 `settings.gradle` 的目录，安装 Android SDK Platform 36，并将 Gradle JDK 设为 17。命令行构建需要在本机配置 Android SDK 路径。

在 Windows PowerShell 中运行以下命令即可构建应用、执行单元测试和静态检查。

```powershell
.\gradlew.bat :app:assembleMvp :app:testMvpUnitTest :app:lintMvp
```

macOS 和 Linux 使用 `sh gradlew :app:assembleMvp :app:testMvpUnitTest :app:lintMvp`。

生成的安装包在 `app/build/outputs/apk/mvp/app-mvp.apk`，使用构建电脑的 Android 开发签名。
## 支持作者

最后，如果这个软件对诸位豪杰有帮助，可以打赏一下小人 qwq

| 微信收款码 | 支付宝收款码 |
| :---: | :---: |
| <img src="./wechatpay.jpg" width="180" alt="微信收款码"> | <img src="./alipay.jpg" width="180" alt="支付宝收款码"> |
