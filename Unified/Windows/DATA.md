# 番映本地识别数据

- calendar.gz 来自 [bangumi-data 0.3.242](https://www.npmjs.com/package/bangumi-data/v/0.3.242)，依据 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 使用。对标题、翻译、日期、类型和外部 ID 做了提取和压缩。
- aliases.gz 是由 [manami-project / anime-offline-database 2026-27](https://github.com/manami-project/anime-offline-database/releases/tag/2026-27) 制作的独立衍生数据库，依 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 和 [DbCL 1.0](https://opendatacommons.org/licenses/dbcl/1-0/) 提供。原始数据及其[许可](https://github.com/manami-project/anime-offline-database/blob/2026-27/LICENSE)由原项目提供。保留有关联 AniList ID 的 TV、电影、网络动画和 OVA 的标题、部分别名、类型、年份和已完结集数。没有打包外部图片。
- 两个文件均为可独立解压的 gzip JSON。生成脚本位于 Unified/Windows/tools/prepare-index.cjs。重新生成时运行以下命令。

    node tools/prepare-index.cjs path/to/bangumi-data/dist/data.json path/to/anime-offline-database-minified.json.zst
