import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync, existsSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, test } from 'node:test';

import { build } from 'vite';

import officecloud, { DEFINITION_PATH, ROUTES_CODE, componentName, logicalId } from '../index.js';

const folders = [];
after(() => folders.forEach((folder) => rmSync(folder, { recursive: true, force: true })));

/**
 * Builds a small front end with the plugin, as its own build does.
 */
async function buildFrontEnd(options, packageName = '@acme/Shop-Front') {
  const root = mkdtempSync(join(tmpdir(), 'officecloud-vite-'));
  folders.push(root);
  writeFileSync(join(root, 'package.json'), JSON.stringify({ name: packageName, private: true }));
  writeFileSync(join(root, 'index.html'), '<!doctype html><html><body><script type="module" src="/main.js"></script></body></html>');
  writeFileSync(join(root, 'main.js'), 'document.body.append("Front end");');
  await build({ root, logLevel: 'silent', configFile: false, plugins: [officecloud(options)] });
  return root;
}

function definition(root) {
  return JSON.parse(readFileSync(join(root, 'dist', DEFINITION_PATH), 'utf8'));
}

test('bundle carries its definition', async () => {
  const root = await buildFrontEnd();
  const described = definition(root);
  assert.equal(described.Format, 'officecloud.component');
  assert.equal(described.Version, 1);
  assert.equal(described.Component, 'acme-shop-front', 'Named after the package');
  assert.ok(existsSync(join(root, 'dist', 'index.html')), 'Bundle built as normal');
});

test('private bucket read only by the distribution', async () => {
  const resources = definition(await buildFrontEnd()).Resources;
  const bucket = resources.FilesBucketAcmeShopFront;
  assert.equal(bucket.Type, 'AWS::S3::Bucket');
  assert.equal(bucket.Properties.PublicAccessBlockConfiguration.RestrictPublicBuckets, true);
  const statements = resources.FilesPolicyAcmeShopFront.Properties.PolicyDocument.Statement;
  assert.equal(statements[0].Principal.Service, 'cloudfront.amazonaws.com');
  assert.equal(statements[0].Action, 's3:GetObject', 'Read only');
  assert.match(statements[0].Condition.StringEquals['AWS:SourceArn']['Fn::Sub'], /distribution\/\$\{Distribution\}$/);
  assert.equal(statements[1].Effect, 'Deny', 'TLS only');
  assert.equal(resources.FilesAccessAcmeShopFront.Properties.OriginAccessControlConfig.OriginAccessControlOriginType, 's3');
});

test('every resource is hosting, so left out when run locally', async () => {
  const resources = definition(await buildFrontEnd()).Resources;
  assert.ok(Object.keys(resources).length > 0);
  for (const [id, resource] of Object.entries(resources)) {
    assert.equal(resource.Local, false, id);
  }
});

test('built files uploaded to the bucket, without the definition', async () => {
  const described = definition(await buildFrontEnd());
  assert.deepEqual(described.Uploads, [
    { Type: 'files', Output: 'FilesBucketAcmeShopFront', Exclude: ['.officecloud/'] }
  ]);
  assert.deepEqual(described.Outputs.FilesBucketAcmeShopFront, { Ref: 'FilesBucketAcmeShopFront' });
});

test('default origin of the shared distribution', async () => {
  const frontDoor = definition(await buildFrontEnd()).Parts['front-door'].Default;
  assert.equal(frontDoor.Id, 'FrontEndAcmeShopFront');
  assert.deepEqual(frontDoor.Origin.DomainName, { 'Fn::GetAtt': ['FilesBucketAcmeShopFront', 'RegionalDomainName'] });
  assert.deepEqual(frontDoor.Behaviour.AllowedMethods, ['GET', 'HEAD'], 'Files are only read');
  assert.equal(frontDoor.Behaviour.FunctionAssociations[0].EventType, 'viewer-request');
});

test('own routes return index.html', () => {
  const handler = new Function(ROUTES_CODE + '\nreturn handler;')();
  const route = (uri) => handler({ request: { uri } }).uri;
  assert.equal(route('/account/settings'), '/index.html');
  assert.equal(route('/'), '/index.html');
  assert.equal(route('/assets/index-a1b2c3.js'), '/assets/index-a1b2c3.js', 'Files served as they are');
  assert.equal(route('/.well-known/apple-app-site-association'), '/.well-known/apple-app-site-association');
});

test('routes can be turned off', async () => {
  const described = definition(await buildFrontEnd({ routes: false }));
  assert.equal(described.Resources.RoutesAcmeShopFront, undefined);
  assert.equal(described.Parts['front-door'].Default.Behaviour.FunctionAssociations, undefined);
});

test('content security policy sources and component name given', async () => {
  const described = definition(
    await buildFrontEnd({ component: 'shop', contentSecurityPolicy: { 'img-src': ['https://images.example.com'] } })
  );
  assert.equal(described.Component, 'shop');
  assert.deepEqual(described.Parts['content-security-policy'].Sources, { 'img-src': ['https://images.example.com'] });
});

test('invalid options refused', () => {
  assert.throws(() => officecloud({ component: 'Has Spaces' }), /Component name/);
  assert.throws(() => officecloud({ contentSecurityPolicy: { 'img-src': ['a; script-src *'] } }), /one source/);
  assert.throws(() => officecloud({ contentSecurityPolicy: { 'IMG': ['https://a.example.com'] } }), /directive/);
});

test('names as OfficeCloud does in Java', () => {
  assert.equal(logicalId('FilesBucket', 'acme-shop-front'), 'FilesBucketAcmeShopFront');
  assert.equal(componentName('@acme/Shop_Front'), 'acme-shop-front');
  assert.equal(componentName('2fa'), 'app-2fa');
});

test('built page records how it is used', async () => {
  const root = await buildFrontEnd();
  const page = readFileSync(join(root, 'dist', 'index.html'), 'utf8');
  const scripts = page.match(/<script[^>]*src="([^"]+)"/g) ?? [];
  assert.equal(scripts.length, 1, 'Bundled with the page own code: ' + page);
  assert.doesNotMatch(page, /alive|officecloud/, 'No name an ad blocker matches');
  const bundle = readFileSync(join(root, 'dist', page.match(/src="\/([^"]+)"/)[1]), 'utf8');
  assert.ok(bundle.includes('/api/alive'), 'Sends to the back end');
  assert.ok(bundle.includes('Front end'), "The page's own code");
});

test('recording use can be moved or turned off', async () => {
  const bundleOf = (root) => {
    const page = readFileSync(join(root, 'dist', 'index.html'), 'utf8');
    return readFileSync(join(root, 'dist', page.match(/src="\/([^"]+)"/)[1]), 'utf8');
  };
  assert.ok(bundleOf(await buildFrontEnd({ alive: { path: '/api/here' } })).includes('/api/here'));
  const off = bundleOf(await buildFrontEnd({ alive: false }));
  assert.ok(!off.includes('/api/alive') && !off.includes('x-amz-content-sha256'), 'Nothing recorded');
  assert.throws(() => officecloud({ alive: { path: 'https://elsewhere.example.com/x' } }), /plain path/);
});
