# Data sources

## NGA Geographic Names Server

本包的地名、别名、行政区归属及坐标来自美国 National Geospatial-Intelligence Agency（NGA）维护的 Geographic Names Server（GNS）。构建使用 GNS 提供的中国预生成离线文件：

- 数据页：https://geonames.nga.mil/geonames/GNSData/
- 中国文件：https://geonames.nga.mil/geonames/GNSData/China.zip
- 数据字典：https://geonames.nga.mil/geonames/GNSSearch/GNSDocs/pdfdocs/GNS_Data_Dictionary.pdf

1.0.0 数据快照：

- GNS 文件日期：2026-08-03
- `China.zip` 大小：209,095,427 bytes
- SHA-256：`8e50c060d5da677ef5d669253efc92b4537f86c288bb271573891b1982370007`
- 生成结果：2,457 个地点，覆盖 31 个 GNS 中国文件中的省级行政区

GNS 官方主页明确说明：GNS 数据没有许可要求或使用限制；数据页也说明 foreign geographic names data freely available。中国离线包另附 NGA disclaimer。这里的说明适用于 NGA 原始数据，不改变本项目代码的 MIT License。

建议引用方式（按 NGA 数据页提供的 citation note）：

> Toponymic information is based on the Geographic Names Database, containing official standard names approved by the United States Board on Geographic Names and maintained by the National Geospatial-Intelligence Agency.

NGA 名称、缩写和印章受美国法律保护；本项目与 NGA 无隶属、认可或背书关系。GNS 还提醒：地名和相关信息不代表美国政府对地理实体主权的立场，NGA 不对第三方使用 GNS 坐标负责。

## Coordinate reference system

GNS 的十进制度坐标字段 `lat_dd`、`long_dd` 以 World Geodetic System 1984（WGS84）表示。本包直接保留这两个字段，并转换为 JSON 中的 `latitude`、`longitude`，不做 GCJ-02 或 BD-09 偏移。

## Administrative divisions

省级和地级行政单位的名称、代码、类型及父子关系来自民政部国家地名信息库公开的行政区划接口：

- 官方接口说明：https://dmfw.mca.gov.cn/interface.html
- 官方接口：https://dmfw.mca.gov.cn/9095/xzqh/getList
- 民政部行政区划代码页面：https://www.mca.gov.cn/n156/n186/index.html

构建环境无法稳定通过官方站点的访问防护，因此当前快照通过开源镜像 `yzchan/district` 获取；该镜像说明其数据来自国家地名信息库，并以 MIT License 发布：

- 镜像仓库：https://github.com/yzchan/district
- 使用文件：https://raw.githubusercontent.com/yzchan/district/main/data/distict.json
- 镜像标注的数据日期：2026-05-18
- 文件大小：1,081,533 bytes
- SHA-256：`4020e26e70d54847f78f7ac64e901d2ef01bf97953029d406cc958c1153ebc2e`

本包仅提取当前 GNS 中国快照对应的 31 个大陆省级行政区，以及地级单位和省直辖县级单位。直辖市作为第二级下拉选项时返回自身。Hong Kong、Macau 和 Taiwan 不在本次默认行政区快照内。

行政区划源不提供本包使用的 WGS84 坐标。`scripts/build-administrative-data.mjs` 先按标准名称、行政后缀、省份和拼音在现有 GNS 精简数据中匹配；对未命中项，再回查同一份 `China.zip`，仅接受“省份 + 官方名称拼音”一致的 populated place，并按 GNS designation 层级和中文名称证据选择唯一候选。无法唯一确认时写入 `location: null`，并记录到 `data-reports/administrative-match-report.json`，不静默选择第一个候选。

镜像 MIT License 的完整文本见 [THIRD-PARTY-NOTICES.md](./THIRD-PARTY-NOTICES.md)。项目代码的 MIT License 不应被解释为民政部原始公开数据的许可声明。

## Transformation

`scripts/build-data.mjs` 执行以下确定性转换：

1. 读取中国离线包中的 populated-place 文件；
2. 保留 `PPLC`、`PPLA`、`PPLA2`、`PPLA3` 行政中心，以及标准中文名称以“市”结尾的 `PPL`；
3. 按 GNS UFI 合并同一地点的多条名称记录；
4. 优先选择最短的标准中文名作为 `name`，其余名称去重后写入 `aliases`；
5. 将 GNS `adm1` 映射为中文省级行政区名称；无法识别省级代码的异常记录不进入结果，并由脚本给出警告；
6. 只输出 `name`、`province`、`latitude`、`longitude`、`aliases`。

原始离线包不随 npm 包分发。生成后的数据是对原始数据的筛选、字段裁剪和格式转换。

## Data freshness

GNS 和行政区划都会持续更新。npm 包版本只代表生成时的数据快照；每次更新数据后应运行测试、检查记录数、行政区差异、未匹配报告及抽样坐标，再发布新版本。
