# CTP SDK

Linux x86-64 CTP SDK **v6.7.11**，用于 `ctp-adapter` 实盘构建。

来源：190 `root@101.43.54.190:/opt/finrobot/ors/third_party/ctp/linux`，2026-12-04 同步。

## 内容

```text
linux/
├── include/
│   ├── ThostFtdcMdApi.h
│   ├── ThostFtdcTraderApi.h
│   ├── ThostFtdcUserApiDataType.h
│   └── ThostFtdcUserApiStruct.h
└── lib/
    ├── error.dtd
    ├── error.xml
    ├── libthostmduserapi_se.so
    └── libthosttraderapi_se.so
```

## 校验

```text
9c6d321f3d880e1c91ec225cc46950f8aa1502f43fc9f41d1d92f10ee04d190a  lib/libthostmduserapi_se.so
ad4da95953ea5d0f4ed28ac746462ddba1f3434d0df1727919ae0d97591b4085  lib/libthosttraderapi_se.so
```

两个 `.so` 均为 ELF 64-bit x86-64。

## 使用

构建脚本默认使用本目录：

```bash
bash tools/build_ctp_live.sh
bash tools/build_ctp_aeron.sh
```

覆盖路径：

```bash
CTP_HOME=/path/to/ctp bash tools/build_ctp_live.sh
```

## 注意

- 该 SDK 来自 SimNow / 上期技术，仓库内没有单独的再分发许可证文件；使用和分发前请确认授权范围。
- 仅包含 Linux x86-64；macOS/Windows 版本需自行下载。
