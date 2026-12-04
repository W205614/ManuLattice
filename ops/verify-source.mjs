import { randomBytes, randomUUID } from 'node:crypto'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, mkdirSync, writeFileSync, statSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import assert from 'node:assert/strict'

const root = fileURLToPath(new URL('../', import.meta.url))
const project = 'manulattice-source-' + randomUUID().slice(0, 8)
const port = await new Promise((resolve, reject) => {
  const server = createServer().once('error', reject).listen(0, '127.0.0.1', () => {
    const { port } = server.address()
    server.close(error => error ? reject(error) : resolve(port))
  })
})
const secrets = mkdtempSync(join(tmpdir(), 'manulattice-source-'))
const bad = join(secrets, 'invalid-fixture')
const repeat = join(secrets, 'repeat-fixture')
mkdirSync(bad, { mode: 0o700 })
mkdirSync(repeat, { mode: 0o700 })
const values = Object.fromEntries(['db-ops', 'db-migrate', 'db-app', 'bootstrap-password']
  .map(name => [name, randomBytes(24).toString('base64url')]))
for (const [name, value] of Object.entries(values)) {
  // Docker bind mounts retain the file mode. The private parent protects host access.
  writeFileSync(join(secrets, name), value, { mode: 0o444 })
  const invalid = name === 'db-migrate' || name === 'bootstrap-password'
  writeFileSync(join(bad, name), invalid ? randomBytes(24).toString('base64url') : value, { mode: 0o444 })
  writeFileSync(join(repeat, name), name === 'bootstrap-password' ? randomBytes(24).toString('base64url') : value,
    { mode: 0o444 })
}

const flags = process.argv.slice(2)
const imagesMode = flags.includes('--images')
const agentMode = flags.find(flag => flag === '--agent-stub' || flag === '--agent-model')
assert.equal(flags.length, Number(imagesMode) + Number(Boolean(agentMode)), 'Unknown source verification mode')
const env = {
  ...process.env,
  MANULATTICE_SECRET_DIR: secrets,
  MANULATTICE_PORT: String(port),
  MANULATTICE_COOKIE_SECURE: 'false',
  MANULATTICE_API_IMAGE: imagesMode ? process.env.MANULATTICE_API_IMAGE : `manulattice-api:${project}`,
  MANULATTICE_WEB_IMAGE: imagesMode ? process.env.MANULATTICE_WEB_IMAGE : `manulattice-web:${project}`,
}
assert.ok(env.MANULATTICE_API_IMAGE && env.MANULATTICE_WEB_IMAGE, 'Set API and Web candidate references for --images')
const composeArgs = ['compose', '--project-name', project, '-f', 'compose.yaml', '-f',
  imagesMode ? 'compose.images.yaml' : 'compose.source.yaml']
if (agentMode) {
  const token = join(secrets, 'agent-token')
  writeFileSync(token, randomBytes(32).toString('base64url'), { mode: 0o444 })
  env.MANULATTICE_AGENT_TOKEN_FILE = token
  env.MANULATTICE_AGENT_IMAGE = imagesMode ? process.env.MANULATTICE_AGENT_IMAGE : `manulattice-agent:${project}`
  assert.ok(env.MANULATTICE_AGENT_IMAGE, 'Set the Agent candidate reference for --images')
  composeArgs.push('-f', 'compose.agent.yaml')
  if (!imagesMode) composeArgs.push('-f', 'compose.agent.source.yaml')
  if (agentMode === '--agent-stub') {
    const key = join(secrets, 'model-key')
    writeFileSync(key, 'isolated-synthetic-provider-token', { mode: 0o444 })
    env.MANULATTICE_MODEL_KEY_FILE = key
    env.MANULATTICE_MODEL_ENDPOINT = 'http://model-fixture:8001/v1/chat/completions'
    env.MANULATTICE_MODEL_NAME = 'synthetic-model'
    composeArgs.push('-f', 'ops/compose.agent.fixture.yaml')
  } else {
    assert.ok(env.MANULATTICE_MODEL_ENDPOINT && env.MANULATTICE_MODEL_NAME &&
      env.MANULATTICE_MODEL_KEY_FILE && statSync(env.MANULATTICE_MODEL_KEY_FILE).isFile(),
    'Configure the model endpoint, model name and approved key file for real acceptance')
  }
}

if (process.env.MANULATTICE_VERIFY_COMPOSE_OVERRIDE) {
  composeArgs.push('-f', process.env.MANULATTICE_VERIFY_COMPOSE_OVERRIDE)
}

function docker(args, { capture = false, environment = env, expectedFailure = false } = {}) {
  const result = spawnSync('docker', args, {
    cwd: root, env: environment, encoding: 'utf8', stdio: capture ? 'pipe' : 'inherit',
  })
  if (result.error) throw result.error
  if (expectedFailure) {
    assert.ok(result.status > 0, `Expected failure from docker ${args.join(' ')}`)
  } else {
    assert.equal(result.status, 0, result.stderr || `docker ${args.join(' ')}`)
  }
  return capture ? result.stdout.trim() + '\n' + result.stderr.trim() : ''
}

function compose(args, options) {
  return docker([...composeArgs, ...args], options)
}

const existing = docker(['ps', '-a', '-q', '--filter', 'label=com.docker.compose.project=' + project], { capture: true })
assert.equal(existing.trim(), '', 'The verification project must start without containers')
const volumes = docker(['volume', 'ls', '-q', '--filter', 'label=com.docker.compose.project=' + project], { capture: true })
assert.equal(volumes.trim(), '', 'The verification project must start without volumes')

const url = 'http://127.0.0.1:' + port
console.log(`Isolated project ${project}; environment ${url}`)
let stackStarted = false
try {
  if (imagesMode) {
    for (const ref of [env.MANULATTICE_API_IMAGE, env.MANULATTICE_WEB_IMAGE, ...(agentMode ? [env.MANULATTICE_AGENT_IMAGE] : [])]) {
      const identity = docker(['image', 'inspect', '--format', '{{.Id}} {{.Os}}/{{.Architecture}}', ref], { capture: true }).trim()
      console.log(`Candidate ${ref}: ${identity}`)
    }
  } else compose(['build', 'api', 'web', ...(agentMode ? ['agent'] : [])])
  stackStarted = true
  compose(['up', '-d', '--no-build', '--wait', '--wait-timeout', '180'])
  const web = compose(['ps', '-q', 'web'], { capture: true }).trim()
  assert.equal(docker(['inspect', '-f', '{{index .Config.Labels "com.docker.compose.project"}}', web],
    { capture: true }).trim(), project)
  assert.equal(compose(['port', 'web', '8080'], { capture: true }).trim(), '127.0.0.1:' + port)
  const db = compose(['ps', '-q', 'db'], { capture: true }).trim()
  assert.match(docker(['inspect', '-f', '{{range .Mounts}}{{.Name}}:{{.Destination}}{{end}}', db],
    { capture: true }), new RegExp(project + '_database:/var/lib/postgresql'))
  assert.equal(compose(['exec', '-T', 'db', 'psql', '-X', '-U', 'manulattice_ops', '-d', 'manulattice',
    '-Atqc', 'SELECT count(*) FROM app.factory'], { capture: true }).trim(), '0')

  const init = ['run', '--rm', '--no-deps']
  const east = [...init, 'bootstrap', 'bootstrap', 'east', '东厂', 'Asia/Shanghai', 'east-admin']
  const west = [...init, 'bootstrap', 'bootstrap', 'west', '西厂', 'Asia/Shanghai', 'west-admin']
  const offset = 12 - new Date().getUTCHours()
  const productionZone = offset === 0 ? 'UTC' : 'Etc/GMT' + (offset > 0 ? '-' : '+') + Math.abs(offset)
  const production = [...init, 'bootstrap', 'bootstrap', 'manufacture', '生产样板厂', productionZone, 'manufacture-admin']
  const invalid = { ...env, MANULATTICE_SECRET_DIR: bad }
  assert.match(compose([...init, 'db-init'], { capture: true }), /credentials verified/)
  assert.match(compose([...init, 'db-init'], { capture: true, expectedFailure: true, environment: invalid }),
    /password authentication failed/)
  assert.match(compose([...init, 'migrate'], { capture: true, expectedFailure: true, environment: invalid }),
    /password authentication failed/)
  assert.match(compose(east, { capture: true }), /Initialized: east/)
  assert.match(compose(west, { capture: true }), /Initialized: west/)
  assert.match(compose(production, { capture: true }), /Initialized: manufacture/)

  assert.match(compose(east, { capture: true, environment: { ...env, MANULATTICE_SECRET_DIR: repeat } }),
    /Already initialized: east/)
  assert.match(compose([...init, 'bootstrap', 'bootstrap', 'east', '更名东厂', 'Asia/Shanghai', 'east-admin'],
    { capture: true, expectedFailure: true }), /different initialization parameters/)

  const results = join(root, '.local', 'ops', project, 'browser')
  const browser = spawnSync(process.execPath, ['node_modules/@playwright/test/cli.js', 'test', '--output', results], {
    cwd: join(root, 'web'), stdio: 'inherit', env: {
      ...process.env,
      MANULATTICE_E2E_URL: url,
      MANULATTICE_E2E_ADMIN_PASSWORD: values['bootstrap-password'],
      MANULATTICE_E2E_AGENT: agentMode === '--agent-model' ? 'real' : agentMode === '--agent-stub' ? 'stub' : '',
    },
  })
  if (browser.error) throw browser.error
  assert.equal(browser.status, 0, 'Browser acceptance failed')

  compose(['up', '-d', '--no-deps', '--force-recreate', '--wait', '--wait-timeout', '90', 'db'])
  compose(['up', '-d', '--wait', '--wait-timeout', '90'])
  assert.equal(compose(['exec', '-T', 'db', 'psql', '-X', '-U', 'manulattice_ops', '-d', 'manulattice',
    '-Atqc', 'SELECT count(*) FROM app.installation'], { capture: true }).trim(), '3')
  const current = await fetch(url + '/api/v1/session/csrf', { signal: AbortSignal.timeout(5000) })
  assert.equal(current.status, 200)
  console.log(`${imagesMode ? 'Image' : 'Source'} installation, cold-start and browser acceptance passed.`)
} finally {
  if (stackStarted) compose(['stop'])
  console.log(`Verification project retained in stopped state if created: ${project}`)
}
