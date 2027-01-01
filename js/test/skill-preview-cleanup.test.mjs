import test from 'node:test'
import assert from 'node:assert/strict'
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const STAGE_NM = process.env.DSH_STAGE_NM || resolve(HERE, '../../toolchains/out/engine-build/stage/node_modules')
const stageNm = existsSync(STAGE_NM) ? STAGE_NM : undefined

function tmp() { return mkdtempSync(join(tmpdir(), 'skill-preview-test-')) }

async function skillsModule() {
  const root = tmp()
  cpSync(join(HERE, '../packages/plugin-extensions'), join(root, 'pkg'), { recursive: true })
  symlinkSync(stageNm, join(root, 'node_modules'))
  return { mod: import(pathToFileURL(join(root, 'pkg/skills.js')).href), root }
}

function fixture(base) {
  return {
    staging: join(base, 'staging'),
    skills: join(base, 'skills'),
    skillsDisabled: join(base, 'skills-disabled'),
  }
}

test('failed skill previews remove their staged extraction immediately', { skip: stageNm ? false : 'DSH_STAGE_NM not built' }, async (t) => {
  const { mod, root } = await skillsModule()
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const { createSkills } = await mod
  const base = tmp()
  t.after(() => rmSync(base, { recursive: true, force: true }))
  const bad = join(base, 'not-a-skill')
  mkdirSync(bad)
  writeFileSync(join(bad, 'readme.txt'), 'no SKILL.md here')

  const s = createSkills({ paths: fixture(base) })
  await assert.rejects(s.preview(bad), /skill-invalid/)
  const stageDir = join(base, 'staging', 'skills')
  assert.equal(readdirSync(stageDir).length, 0, 'failed preview must not leave a directory in staging/skills')
})

test('restart orphan preview dirs are swept at startup and active ones survive until import', { skip: stageNm ? false : 'DSH_STAGE_NM not built' }, async (t) => {
  const { mod, root } = await skillsModule()
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const { createSkills } = await mod
  const base = tmp()
  t.after(() => rmSync(base, { recursive: true, force: true }))
  const paths = fixture(base)

  // Left over from a previous engine process: none of these can ever be imported again.
  mkdirSync(join(paths.staging, 'skills', 'orphan-a'), { recursive: true })
  mkdirSync(join(paths.staging, 'skills', 'orphan-b'), { recursive: true })
  writeFileSync(join(paths.staging, 'skills', 'orphan-a', 'SKILL.md'), 'partial')

  const s = createSkills({ paths })
  assert.deepEqual(readdirSync(join(paths.staging, 'skills')), [], 'orphans must be gone at createSkills')

  const good = join(base, 'good-skill')
  mkdirSync(good)
  writeFileSync(join(good, 'SKILL.md'), '---\nname: good-skill\ndescription: test\n---\n# body\n')
  const p = await s.preview(good)
  assert.equal(p.skills.length, 1)
  assert.equal(readdirSync(join(paths.staging, 'skills')).length, 1)
  const r = s.import(p.previewId, ['good-skill'], [])
  assert.deepEqual(r.imported, ['good-skill'])
  assert.equal(readdirSync(join(paths.staging, 'skills')).length, 0, 'import removes its preview dir')
  assert.ok(existsSync(join(paths.skills, 'good-skill', 'SKILL.md')))
})
