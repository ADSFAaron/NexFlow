/*
 * Copyright 2026 NexFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.nexflow.store.tools

import com.nexflow.core.flowschema.FlowCapabilities
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.FlowSchemaV2
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.NexArchive
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.core.flowschema.NexArchiveSource
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.core.flowschema.requirementsFor
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.nio.file.Files
import kotlin.system.exitProcess

private const val USAGE = """flow-store-tools <command> [options]

  validate     --repo DIR --catalog FILE [--base DIR] [--json FILE] [--format text|github]
               Check every flow in DIR, and dry-run the ones that pass. With --base (the target
               branch's checkout), also require a higher version for changed flows and refuse
               removed or renamed ones. --json writes the results for a workflow to read;
               --format github adds an error annotation per problem.
  dry-run      --repo DIR --slug SLUG
               Run one flow with every action stubbed and print the steps it takes.
  build-index  --repo DIR --catalog FILE --out DIR [--authors FILE] [--now ISO-8601] [--source URL]
               Write index.json, the bundles, and the store's web pages. --authors is a JSON object
               of slug to login; --source is where the pages link a flow's folder to.
  schema-v2    [--catalog FILE]
               Print the Flow v2 JSON Schema draft. App and Store still use their current format.
  validate-v2  --flow FILE [--flavor github|play] [--app-version VERSION] [--capabilities FILE]
               Validate one v2 flow against the shared contract. Prints JSON Pointers.
  pack-v2      --flow FILE [--assets-root DIR] --out FILE
               Package one Flow v2 document and the assets declared by it.
  verify-pack  --pack FILE
               Check the manifest, sizes, SHA-256, Flow v2 schema, and declared assets.
  verify-evidence --archive FILE
               Check a demonstration or diagnostic archive and the frozen Flow revision.
  from-export  --export FILE --slug SLUG --lang LANG --repo DIR [--json FILE]
               Turn a NexFlow .flow export into flows/SLUG/{flow.json,meta.json}, personal
               values moved to setup fields. --json lists those fields: each one had a value in
               the export.

Exits 1 when anything failed; the reasons go to stdout, one per line."""

fun main(args: Array<String>) {
    exitProcess(Cli(::println).run(args.toList()))
}

/** The commands, separated from main so tests can run them without exiting the JVM. */
class Cli(private val out: (String) -> Unit) {

    fun run(args: List<String>): Int {
        val command = args.firstOrNull() ?: return usage()
        val options = parse(args.drop(1)) ?: return usage()
        return runCatching {
            when (command) {
                "validate" -> validate(options)
                "dry-run" -> dryRun(options)
                "build-index" -> buildIndex(options)
                "schema-v2" -> printSchemaV2(options)
                "validate-v2" -> validateV2(options)
                "pack-v2" -> packV2(options)
                "verify-pack" -> verifyArchive(File(options.require("pack")), evidence = false)
                "verify-evidence" -> verifyArchive(File(options.require("archive")), evidence = true)
                "from-export" -> fromExport(options)
                else -> usage()
            }
        }.getOrElse { e ->
            out("error: ${e.message}")
            2
        }
    }

    private fun validateV2(options: Map<String, String>): Int {
        val source = File(options.require("flow"))
        val device = options["capabilities"]?.let { path ->
            val text = File(path).inputStream().use(FlowSerializer::readDocument)
            FlowSerializer.checkDocumentBounds(text)
            StoreJson.json.decodeFromString(FlowCapabilities.serializer(), text)
        }
        if (device != null && 2 !in device.acceptedSchemas) {
            out("FAIL /schema_version: This build cannot import Flow v2")
            return 1
        }
        val flavor = options["flavor"] ?: device?.flavor
        require(flavor == null || flavor in setOf("github", "play")) { "--flavor is github or play" }
        val appVersion = options["app-version"] ?: device?.appVersion
        require(device == null || device.flavor == flavor && device.appVersion == appVersion) {
            "Explicit version or flavor does not match capabilities.json"
        }
        val document = FlowSerializer.decodeForVersion(
            source.inputStream().use(FlowSerializer::readDocument), expectedVersion = 2,
        ).getOrElse { error ->
            out("error ${oneLine(error.message.orEmpty())}")
            return 1
        }
        val errors = FlowSchemaValidator.validate(
            document, flavor = flavor, appVersion = appVersion, expectedVersion = 2,
        ).filter { it.isError }
        errors.forEach { out("FAIL ${jsonPointer(it.field)}: ${oneLine(it.message)}") }
        if (errors.isNotEmpty()) return 1
        if (device != null) {
            val unsupportedTypes = document.actions.withIndex().filter { (_, action) ->
                V2Actions.contains(action.type) && action.type !in device.typedActions
            }
            val unsupportedCapabilities = FlowCatalog.bundled.requirementsFor(document).capabilities
                .filter { it.startsWith("ui.") && it !in device.typedCapabilities }
            val locations = device.locationErrors(document)
            locations.forEach { out("FAIL ${jsonPointer(it.field)}: ${oneLine(it.message)}") }
            unsupportedTypes.forEach { (index, action) ->
                out("FAIL /actions/$index/type: ${oneLine(action.type)} is unavailable in this build")
            }
            unsupportedCapabilities.forEach {
                out("FAIL /requirements/capabilities: ${oneLine(it)} is unavailable in this build")
            }
            if (unsupportedTypes.isNotEmpty() || unsupportedCapabilities.isNotEmpty() || locations.isNotEmpty()) return 1
        }
        out("ok ${document.id}")
        return 0
    }

    private fun jsonPointer(field: String): String {
        if (field.startsWith('/')) return oneLine(field)
        return field.split('.', '[', ']', '/').filter { it.isNotEmpty() }
            .joinToString("/", prefix = "/") { it.replace("~", "~0") }
    }

    private fun packV2(options: Map<String, String>): Int {
        val source = File(options.require("flow")).canonicalFile
        val destination = File(options.require("out")).canonicalFile
        val flow = FlowSerializer.decodeForVersion(
            source.inputStream().use(FlowSerializer::readDocument), expectedVersion = 2,
        ).getOrThrow()
        val errors = FlowSchemaValidator.validate(flow, expectedVersion = 2).filter { it.isError }
        require(errors.isEmpty()) { errors.joinToString("\n") { "${it.field}: ${it.message}" } }

        val assetsRoot = (options["assets-root"]?.let(::File) ?: source.parentFile).canonicalFile
        val inputs = buildMap {
            put("flow.json", NexArchiveSource(source, "application/json"))
            flow.assets.orEmpty().forEach { asset ->
                val image = File(assetsRoot, asset.path).canonicalFile
                require(image.toPath().startsWith(assetsRoot.toPath())) { "Asset path escapes --assets-root" }
                put(asset.path, NexArchiveSource(image, asset.mimeType))
            }
        }
        require(inputs.values.none { it.file == destination }) { "--out must be separate from the input files" }
        NexArchive.write(destination, NexArchiveKind.FLOW_PACK, inputs)
        out("ok ${flow.id} (${inputs.size - 1} assets)")
        return 0
    }

    private fun verifyArchive(file: File, evidence: Boolean): Int {
        val staging = Files.createTempDirectory("nexflow-verify-").toFile()
        try {
            NexArchive.verify(file, staging).use { verified ->
                val kind = verified.manifest.kind
                if (!evidence) {
                    require(kind == NexArchiveKind.FLOW_PACK) { "Expected a flowpack manifest" }
                    val flow = checkNotNull(verified.flow)
                    out("ok ${flow.id} (${flow.assets.orEmpty().size} assets)")
                } else {
                    require(kind != NexArchiveKind.FLOW_PACK) { "Expected a demonstration or diagnostic manifest" }
                    if (kind == NexArchiveKind.DIAGNOSTIC) {
                        val summary = verified.file("run.json").inputStream().use(FlowSerializer::readDocument)
                        val revision = StoreJson.json.parseToJsonElement(summary).jsonObject["flow_revision"]?.jsonPrimitive?.content
                        val frozen = verified.manifest.files.single { it.path == verified.manifest.flowPath }
                        require(revision == frozen.sha256) { "Frozen Flow revision does not match run.json" }
                    }
                    out("ok ${kind.name.lowercase()} (${verified.manifest.files.size} files)")
                }
            }
        } finally {
            staging.deleteRecursively()
        }
        return 0
    }

    private fun printSchemaV2(o: Map<String, String>): Int {
        val catalog = o["catalog"]?.let(::loadCatalog) ?: FlowCatalog.bundled
        out(StoreJson.json.encodeToString(FlowSchemaV2.generate(catalog)))
        return 0
    }

    private fun validate(o: Map<String, String>): Int {
        val repo = StoreRepo(File(o.require("repo")))
        val validator = validator(repo, o)
        val base = o["base"]?.let { StoreRepo(File(it)) }
        val entries = repo.flows()
        val flows = entries.map { check(it, validator, base) }

        val problems = mutableListOf<String>()
        val revoked = repo.revoked.revoked.map { it.slug }.toSet()
        if (base != null) {
            val now = entries.map { it.folder }.toSet()
            // Revoking a flow is the one way to take it out: revoked.json and the folder's removal, in one PR.
            base.flows().map { it.folder }.filter { it !in now && it !in revoked }.forEach {
                problems += "$it: a published flow may not be removed or renamed; a maintainer revokes it instead"
            }
        }
        val folders = entries.map { it.folder }.toSet()
        repo.featured.featured.forEach {
            if (it !in folders) problems += "featured.json: \"$it\" is not a flow in flows/"
        }
        repo.maintainers.maintainers.filterNot { LOGIN.matches(it) }.forEach {
            problems += "maintainers.json: \"$it\" is not a GitHub login"
        }

        val result = ValidationResult(flows.all { it.ok } && problems.isEmpty(), flows, problems.map(::oneLine))
        o["json"]?.let { File(it).writeText(StoreJson.json.encodeToString(ValidationResult.serializer(), result) + "\n") }
        val github = when (o["format"]) {
            null, "text" -> false
            "github" -> true
            else -> error("--format is text or github")
        }
        flows.forEach { f ->
            if (f.ok) out("ok ${f.slug} v${f.version} min_app=${f.minAppVersion} flavors=${f.flavors} risks=${f.risks}")
            f.problems.forEach {
                out("FAIL ${f.slug}: $it")
                if (github) out(annotation(f.slug, it))
            }
        }
        result.problems.forEach {
            out("FAIL $it")
            if (github) out(annotation(null, it))
        }
        return if (result.ok) 0 else 1
    }

    /** The rules, then a dry run for a flow that passed them: a flow that cannot run is broken too. */
    private fun check(e: StoreRepo.Entry, validator: StoreValidator, base: StoreRepo?): ValidationResult.Flow {
        val slug = oneLine(e.folder)
        if (e.error != null) return ValidationResult.Flow(slug, ok = false, problems = listOf(oneLine(e.error)))
        val meta = e.meta!!
        val flow = e.flow!!
        val before = base?.flow(e.folder)?.takeIf { it.error == null }?.let { it.meta!! to it.flow!! }
        val report = validator.check(e.folder, meta, flow, before)
        val dry = if (report.ok) DryRun.run(meta, flow) else null
        val problems = report.problems + listOfNotNull(dry?.takeIf { !it.ok }?.let { "dry run: ${it.message}" })
        return ValidationResult.Flow(
            slug = slug,
            version = meta.version,
            ok = problems.isEmpty(),
            problems = problems.map(::oneLine),
            minAppVersion = report.minAppVersion,
            flavors = report.flavors,
            risks = report.risks,
            dryRun = dry?.steps.orEmpty().map(::oneLine),
        )
    }

    private fun dryRun(o: Map<String, String>): Int {
        val entry = StoreRepo(File(o.require("repo"))).flow(o.require("slug")) ?: error("no flow ${o["slug"]}")
        entry.error?.let { error(it) }
        val result = DryRun.run(entry.meta!!, entry.flow!!)
        result.steps.forEach { out(it) }
        if (!result.ok) out("FAIL ${result.message}")
        return if (result.ok) 0 else 1
    }

    private fun buildIndex(o: Map<String, String>): Int {
        val repo = StoreRepo(File(o.require("repo")))
        val authors = o["authors"]?.let {
            StoreJson.json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), File(it).readText())
        }.orEmpty()
        val problems = IndexBuilder.build(
            repo, validator(repo, o), File(o.require("out")), authors, o["now"] ?: Instant.now().toString(),
            source = o["source"] ?: StoreSite.SOURCE,
        )
        problems.forEach { out("FAIL $it") }
        return if (problems.isEmpty()) 0 else 1
    }

    private fun fromExport(o: Map<String, String>): Int {
        val export = File(o.require("export")).inputStream().use { FlowSerializer.decode(it).getOrThrow() }
        val slug = o.require("slug")
        val submission = StoreExport.fromExport(export, slug, o.require("lang"))
        val dir = File(o.require("repo"), "flows/$slug")
        if (dir.exists()) error("flows/$slug already exists")
        dir.mkdirs()
        File(dir, "flow.json").writeText(FlowSerializer.encode(submission.flow) + "\n")
        File(dir, "meta.json").writeText(StoreJson.json.encodeToString(StoreMeta.serializer(), submission.meta) + "\n")
        o["json"]?.let {
            File(it).writeText(StoreJson.json.encodeToString(ListSerializer(SetupField.serializer()), submission.meta.setup) + "\n")
        }
        out("wrote flows/$slug with ${submission.meta.setup.size} setup field(s)")
        submission.meta.setup.forEach { out("  setup ${it.id}: ${it.target.kind} ${it.target.item} ${it.target.key}${if (it.secret) " (secret)" else ""}${if (it.optional) " (optional)" else ""}") }
        return 0
    }

    private fun validator(repo: StoreRepo, o: Map<String, String>) = StoreValidator(
        loadCatalog(o.require("catalog")),
        repo.revoked.revoked.map { it.slug }.toSet(),
    )

    private fun loadCatalog(path: String): FlowCatalog = FlowCatalog.decode(File(path).readText()).also {
        require(it.catalogVersion <= FlowCatalog.CURRENT_VERSION) {
            "catalog version ${it.catalogVersion} is newer than this tool understands; update the tool"
        }
    }

    private fun parse(args: List<String>): Map<String, String>? {
        if (args.size % 2 != 0) return null
        return args.chunked(2).associate { (k, v) -> if (!k.startsWith("--")) return null else k.removePrefix("--") to v }
    }

    private fun Map<String, String>.require(key: String) = this[key] ?: error("missing --$key")

    /**
     * A GitHub Actions error annotation. The text comes from the pull request (a folder name, a
     * key, a URL), so it is escaped: an unescaped newline would let it start a workflow command.
     */
    private fun annotation(slug: String?, problem: String): String {
        val file = when {
            slug == null -> null
            problem.startsWith("meta.json") -> "flows/$slug/meta.json"
            else -> "flows/$slug/flow.json"
        }
        val properties = listOfNotNull(file?.let { "file=${escapeProperty(it)}" }, "title=${escapeProperty(slug ?: "flow store")}")
        return "::error ${properties.joinToString(",")}::${escapeData(problem)}"
    }

    private fun escapeData(s: String) = s.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")

    private fun escapeProperty(s: String) = escapeData(s).replace(":", "%3A").replace(",", "%2C")

    /** Control characters out, so a line of output stays one line. */
    private fun oneLine(s: String) = s.replace(CONTROL, " ")

    private companion object {
        val CONTROL = Regex("[\\u0000-\\u001f\\u007f]")
        val LOGIN = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")
    }

    private fun usage(): Int {
        out(USAGE)
        return 2
    }
}
