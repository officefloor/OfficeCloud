/*
 * Describes a front end's infrastructure for OfficeCloud while Vite builds it.
 *
 * The built bundle carries its definition, in OfficeCloud's shared format, at
 * <outDir>/.officecloud/component.json. OfficeCloud's key command puts it
 * together with the back end: the front end becomes the default origin of the
 * shared CloudFront distribution, behind the same WAF, and its content
 * security policy is combined with what the back end needs.
 *
 * The plugin only describes. It never calls AWS and sends nothing anywhere.
 * It also adds a small script to the built page, alive.js, recording how the
 * front end is used, which sends only to the application's own back end.
 */

import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { ALIVE_PATH } from './alive.js';

/** Format of a component definition, as OfficeCloud reads it. */
export const FORMAT = 'officecloud.component';

/** Version of the format written. */
export const VERSION = 1;

/** Where the built bundle carries its definition. */
export const DEFINITION_PATH = '.officecloud/component.json';

/** Module the built page imports to record how it is used. */
const ALIVE_MODULE = 'virtual:officecloud-alive';

/** File recording how the front end is used. */
const ALIVE_FILE = fileURLToPath(new URL('./alive.js', import.meta.url));

/** AWS managed cache policy CachingOptimized. */
export const CACHING_OPTIMIZED = '658327ea-f89d-4fab-a63d-7e88639e58f6';

/**
 * Code of the CloudFront Function serving the front end's own routes: a path
 * with no file extension, such as /account/settings, returns /index.html.
 * Files under /.well-known/ are served as they are, as some have no extension.
 */
export const ROUTES_CODE = `function handler(event) {
  var request = event.request;
  var uri = request.uri;
  if (uri.indexOf('/.well-known/') === 0) {
    return request;
  }
  var lastSlash = uri.lastIndexOf('/');
  if (uri.lastIndexOf('.') <= lastSlash) {
    request.uri = '/index.html';
  }
  return request;
}`;

/**
 * Makes a logical id from a name, as OfficeCloud does in Java.
 *
 * @param {string} prefix Prefix, such as FilesBucket.
 * @param {string} name Name.
 * @returns {string} Logical id: letters and digits only.
 */
export function logicalId(prefix, name) {
  let id = prefix;
  let isUpper = true;
  for (const character of name) {
    if (/^[A-Za-z0-9]$/.test(character)) {
      id += isUpper ? character.toUpperCase() : character;
      isUpper = false;
    } else {
      isUpper = true;
    }
  }
  return id;
}

/**
 * Obtains a component name from a package name, as OfficeCloud names a Java
 * component from its artifact id.
 *
 * @param {string} packageName Package name, such as @acme/shop-front.
 * @returns {string} Component name, such as acme-shop-front.
 */
export function componentName(packageName) {
  let name = String(packageName).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');
  if (name.length === 0 || !/^[a-z]/.test(name)) {
    name = 'app' + (name.length === 0 ? '' : '-' + name);
  }
  return name.length > 40 ? name.substring(0, 40).replace(/-+$/, '') : name;
}

/**
 * Checks the content security policy sources, as OfficeCloud does in Java.
 */
function checkContentSecurityPolicy(policy) {
  const sources = {};
  for (const [directive, values] of Object.entries(policy ?? {})) {
    if (!/^[a-z][a-z-]*$/.test(directive)) {
      throw new Error(`Invalid content security policy directive ${directive}`);
    }
    if (!Array.isArray(values)) {
      throw new Error(`Content security policy ${directive} must be a list of sources`);
    }
    sources[directive] = values.map((value) => {
      const source = String(value).trim();
      if (source.length === 0 || /[;,\s]/.test(source)) {
        throw new Error(`Content security policy source for ${directive} must be one source: ${value}`);
      }
      return source;
    });
  }
  return sources;
}

/**
 * Describes the front end, as its definition.
 *
 * @param {string} component Name of the component.
 * @param {{ routes: boolean, contentSecurityPolicy: Record<string, string[]> }} options Options.
 * @returns {object} Definition.
 */
export function describe(component, options) {
  const bucket = logicalId('FilesBucket', component);
  const policy = logicalId('FilesPolicy', component);
  const access = logicalId('FilesAccess', component);
  const routes = logicalId('Routes', component);
  const origin = logicalId('FrontEnd', component);
  const distributionArn = {
    'Fn::Sub': 'arn:${AWS::Partition}:cloudfront::${AWS::AccountId}:distribution/${Distribution}'
  };

  const resources = {};

  // Private bucket for the files, encrypted, TLS only, read only by the distribution
  resources[bucket] = {
    Type: 'AWS::S3::Bucket',
    Properties: {
      PublicAccessBlockConfiguration: {
        BlockPublicAcls: true,
        BlockPublicPolicy: true,
        IgnorePublicAcls: true,
        RestrictPublicBuckets: true
      },
      OwnershipControls: { Rules: [{ ObjectOwnership: 'BucketOwnerEnforced' }] },
      BucketEncryption: {
        ServerSideEncryptionConfiguration: [{ ServerSideEncryptionByDefault: { SSEAlgorithm: 'AES256' } }]
      }
    }
  };
  resources[policy] = {
    Type: 'AWS::S3::BucketPolicy',
    Properties: {
      Bucket: { Ref: bucket },
      PolicyDocument: {
        Version: '2012-10-17',
        Statement: [
          {
            Sid: 'OnlyTheDistributionReads',
            Effect: 'Allow',
            Principal: { Service: 'cloudfront.amazonaws.com' },
            Action: 's3:GetObject',
            Resource: { 'Fn::Sub': '${' + bucket + '.Arn}/*' },
            Condition: { StringEquals: { 'AWS:SourceArn': distributionArn } }
          },
          {
            Sid: 'OnlyTls',
            Effect: 'Deny',
            Principal: '*',
            Action: 's3:*',
            Resource: [{ 'Fn::GetAtt': [bucket, 'Arn'] }, { 'Fn::Sub': '${' + bucket + '.Arn}/*' }],
            Condition: { Bool: { 'aws:SecureTransport': 'false' } }
          }
        ]
      }
    }
  };

  // The distribution signs its requests to the bucket
  resources[access] = {
    Type: 'AWS::CloudFront::OriginAccessControl',
    Properties: {
      OriginAccessControlConfig: {
        Name: { 'Fn::Sub': '${AWS::StackName}-' + component },
        OriginAccessControlOriginType: 's3',
        SigningBehavior: 'always',
        SigningProtocol: 'sigv4'
      }
    }
  };

  // Default origin and behaviour of the shared distribution
  const behaviour = {
    ViewerProtocolPolicy: 'redirect-to-https',
    AllowedMethods: ['GET', 'HEAD'],
    CachedMethods: ['GET', 'HEAD'],
    CachePolicyId: CACHING_OPTIMIZED,
    Compress: true
  };
  if (options.routes) {
    resources[routes] = {
      Type: 'AWS::CloudFront::Function',
      Properties: {
        Name: { 'Fn::Sub': '${AWS::StackName}-routes' },
        AutoPublish: true,
        FunctionConfig: { Comment: `Serves the front end's own routes of ${component}`, Runtime: 'cloudfront-js-2.0' },
        FunctionCode: ROUTES_CODE
      }
    };
    behaviour.FunctionAssociations = [
      { EventType: 'viewer-request', FunctionARN: { 'Fn::GetAtt': [routes, 'FunctionARN'] } }
    ];
  }

  // All of it is hosting, which runs by other means locally, the built files
  // served beside the function, so it is left out there
  for (const resource of Object.values(resources)) {
    resource.Local = false;
  }

  return {
    Format: FORMAT,
    Version: VERSION,
    Component: component,
    Resources: resources,
    Outputs: { [bucket]: { Ref: bucket } },
    // The deployer uploads the built files to the bucket, without this definition
    Uploads: [{ Type: 'files', Output: bucket, Exclude: ['.officecloud/'] }],
    Parts: {
      'front-door': {
        Default: {
          Id: origin,
          Origin: {
            DomainName: { 'Fn::GetAtt': [bucket, 'RegionalDomainName'] },
            OriginAccessControlId: { 'Fn::GetAtt': [access, 'Id'] },
            S3OriginConfig: { OriginAccessIdentity: '' }
          },
          Behaviour: behaviour
        }
      },
      'content-security-policy': { Sources: options.contentSecurityPolicy }
    }
  };
}

/**
 * Writes a file whole, so a failed build never leaves it half written.
 */
function writeWhole(file, content) {
  mkdirSync(dirname(file), { recursive: true });
  const temporary = file + '.tmp';
  writeFileSync(temporary, content, 'utf8');
  renameSync(temporary, file);
}

/**
 * The Vite plugin.
 *
 * @param {import('./index').OfficeCloudOptions} [options] Options.
 * @returns {import('vite').Plugin} Plugin.
 */
export default function officecloud(options = {}) {
  const routes = options.routes !== false;
  const alive = options.alive === false ? undefined : { path: options.alive?.path ?? ALIVE_PATH };
  if (alive && !/^\/[A-Za-z0-9/_-]*$/.test(alive.path)) {
    throw new Error(`Path recording use must be a plain path on the application, such as ${ALIVE_PATH}: ${alive.path}`);
  }
  const contentSecurityPolicy = checkContentSecurityPolicy(options.contentSecurityPolicy);
  if (options.component !== undefined && !/^[a-z][a-z0-9-]{0,39}$/.test(options.component)) {
    throw new Error(
      `Component name must be lower case letters, digits and hyphens, starting with a letter: ${options.component}`
    );
  }

  let config;
  return {
    name: 'officecloud',
    apply: 'build',

    configResolved(resolved) {
      config = resolved;
    },

    // Records how the page is used, bundled with the page's own code
    transformIndexHtml: {
      order: 'pre',
      handler() {
        return alive ? [{ tag: 'script', attrs: { type: 'module' }, children: `import '${ALIVE_MODULE}';`, injectTo: 'body' }] : [];
      }
    },

    resolveId(id) {
      return id === ALIVE_MODULE ? '\0' + ALIVE_MODULE : undefined;
    },

    load(id) {
      if (id !== '\0' + ALIVE_MODULE) {
        return undefined;
      }
      return `import { start } from ${JSON.stringify(ALIVE_FILE)};\nstart(${JSON.stringify(alive)});\n`;
    },

    closeBundle() {
      // Only the bundle the browser loads, not a server build
      if (config.build.ssr) {
        return;
      }
      const environment = this.environment;
      if (environment && environment.name && environment.name !== 'client') {
        return;
      }

      // Component named after the package, unless given
      let component = options.component;
      if (component === undefined) {
        const packageFile = join(config.root, 'package.json');
        const packageName = existsSync(packageFile) ? JSON.parse(readFileSync(packageFile, 'utf8')).name : undefined;
        component = packageName ? componentName(packageName) : 'frontend';
      }

      const outDir = resolve(config.root, config.build.outDir);
      if (routes && !existsSync(join(outDir, 'index.html'))) {
        this.warn(`No index.html in ${outDir}, which the front end's own routes return`);
      }
      const definition = describe(component, { routes, contentSecurityPolicy });
      writeWhole(join(outDir, DEFINITION_PATH), JSON.stringify(definition, null, 2) + '\n');
    }
  };
}
