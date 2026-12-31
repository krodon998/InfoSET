// node >= 23.6  node vault-native-check.mjs /path/to/aire-private-vault/index.ts
// Isolate Deno environment and Postgres. Run actual handlers, PKCE, grants and envelope encryption.
import fs from 'node:fs'
import assert from 'node:assert/strict'
import { createHash, randomBytes, randomUUID } from 'node:crypto'
const base='https://vault.test/functions/v1/aire-private-vault'
const env={SUPABASE_URL:'https://vault.test',SUPABASE_DB_URL:'fixture', AIRE_MASTER_KEY:randomUUID(),AIRE_ACCESS_TOKEN:randomUUID()}
globalThis.Deno={env:{get:k=>env[k]}}
let cfg, entry
const codes=new Set()
globalThis.Pool=class {
 async connect(){return {
  release(){},
  async queryObject(parts,...v){
    const q=parts.join(' ').trim().replace(/\s+/g,' ')
    let rows=[]
    if(q.startsWith('create table if not exists aire_private.oauth_code_uses')) {}
    else if(q.startsWith('insert into aire_private.oauth_code_uses')){
      if(!codes.has(v[0])){codes.add(v[0]);rows=[{code_hash:v[0]}]}
    }else if(q.includes('from aire_private.config'))rows=[cfg]
    else if(q.startsWith('insert into aire_private.entries')){
      entry={id:randomUUID(),source_tag:v[0],key_version:v[1],cipher_envelope:JSON.parse(v[2]),content_hash:v[3],created_at:'2026-01-01'}
      rows=[entry]
    }else if(q.startsWith('insert into aire_private.entry_metadata_revisions'))entry.category=v[1]
    else if(q.includes('from aire_private.entry_metadata_revisions')&&!q.includes('from aire_private.entries e'))rows=[]
    else if(q.includes('from aire_private.entries')&&entry&&
      (v[0]===entry.id||v[0]===entry.source_tag||q.includes('select e.id,'))) rows=[entry]
    else throw new Error('Unrecognized fixture query: '+q.slice(0,90))
    return {rows}
  }
 }}
}
const src=fs.readFileSync(process.argv[2],'utf8').replace(/^import .*jsr:.*$/gm,'')
const url='data:text/javascript;base64,'+Buffer.from((await import('node:module')).stripTypeScriptTypes(src+'\nexport {sealPrivateJwk}')).toString('base64')
const {default:handler,sealPrivateJwk}=await import(url)
const form={'content-type':'application/x-www-form-urlencoded'}
const post=(path,data,headers={})=>handler.fetch(new Request(base+path,{method:'POST',headers,
 body:data instanceof URLSearchParams?data:JSON.stringify(data)}))
const cb='http://127.0.0.1:52135/infoset/vault'
const site='https://aire-private-vault-personal-20261028.fancytoad13.chatgpt.site'
const proxy=path=>({'x-aire-proxy-path':path})
const bearer=t=>({authorization:'Bearer '+t})
async function flow(scope,resource,tag,plugin=false) {
 const redirect=plugin?'https://chatgpt.com/connector_platform_oauth_redirect':cb
 const req=(name,body,h={})=>plugin?post('',body,{...h,...proxy('/oauth/'+name)}):post('/native/'+name,body,h)
 const registration=await req('register',{redirect_uris:[redirect],token_endpoint_auth_method:'none'})
 assert.equal(registration.status,201)
 const {client_id}=await registration.json()
 const verifier=randomBytes(40).toString('base64url')
 const fields={client_id,resource,scope,redirect_uri:redirect,response_type:'code',state:randomUUID(),
    code_challenge:createHash('sha256').update(verifier).digest('base64url'),code_challenge_method:'S256',...(tag?{entry_tag:tag}:{})}
 const params=(overrides={})=>new URLSearchParams({...fields,decision:'approve',vault_token:env.AIRE_ACCESS_TOKEN,...overrides})
 const authorize=(overrides={})=>req('authorize',params(overrides),form)
 const consent=await handler.fetch(new Request(base+'?'+new URLSearchParams(fields),{headers:proxy('/oauth/authorize')}))
 assert.equal(consent.status,200)
 const html=await consent.text()
 assert.ok(html.includes('action="'+(plugin?site+'/oauth/authorize':base+'/native/authorize')+'"'))
 assert.equal((await authorize({vault_token:'invalid-fixture'})).status,401)
 if(plugin)assert.equal((await post('/native/authorize',params(),form)).status,400)
 else {
   assert.equal((await authorize({state:''})).status,400)
   assert.equal((await authorize({scope:'archive list'})).status,403)
   assert.equal((await authorize({code_challenge_method:'plain'})).status,400)
   assert.equal((await authorize({redirect_uri:'https://example.test/'})).status,400)
   assert.equal((await authorize({resource:site+'/mcp'})).status,403)
   const twice=params();twice.append('state','repeated')
   assert.equal((await req('authorize',twice,form)).status,400)
   const denied=await authorize({decision:'deny',vault_token:''})
   assert.equal(new URL(denied.headers.get('location')).searchParams.get('error'),'access_denied')
 }
 const grant=await authorize()
 assert.equal(grant.status,303)
 const callback=new URL(grant.headers.get('location'))
 assert.equal(callback.origin+callback.pathname,redirect)
 assert.equal(callback.searchParams.get('state'),fields.state)
 assert.equal(callback.searchParams.get('iss'),plugin?site:base+'/native')
 const code=callback.searchParams.get('code');assert.ok(code)
 const exchange=key=>req('token',new URLSearchParams({grant_type:'authorization_code',client_id,code,resource,
    redirect_uri:redirect,code_verifier:key}),form)
 assert.equal((await exchange('w'.repeat(56))).status,400)
 const response=await exchange(verifier);assert.equal(response.status,200)
 const token=await response.json();assert.ok(token.access_token);assert.equal(token.scope,scope)
 assert.equal((await exchange(verifier)).status,400)
 if(tag)assert.equal(token.entry_id,entry.id)
 console.log(scope,plugin?'plugin':'native','201, invalid 401, 303, state, PKCE, exchange and single use OK')
 return token.access_token
}
const tag='AIRE-JRN-'+randomUUID()
const rsa=await crypto.subtle.generateKey({name:'RSA-OAEP',modulusLength:2048,publicExponent:new Uint8Array([1,0,1]),hash:'SHA-256'},true,['encrypt','decrypt'])
cfg={key_version:1,private_key_envelope:await sealPrivateJwk(await crypto.subtle.exportKey('jwk',rsa.privateKey))}
const aes=await crypto.subtle.generateKey({name:'AES-GCM',length:256},true,['encrypt'])
const b64=x=>Buffer.from(x).toString('base64url')
const iv=randomBytes(12)
const envelope={version:1,alg:'RSA-OAEP-256+A256GCM',aad:tag,key_version:1,iv:b64(iv),
 encrypted_key:b64(await crypto.subtle.encrypt({name:'RSA-OAEP'},rsa.publicKey,await crypto.subtle.exportKey('raw',aes))),
 ciphertext:b64(await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:Buffer.from(tag)},aes,Buffer.from('fixture')))}
const archive=await flow('archive',base+'/native/archive')
const result=await post('/native/archive',{source_tag:tag,cipher_envelope:envelope},bearer(archive))
assert.equal(result.status,200);assert.equal((await result.json()).id,entry.id)
const list=await flow('list',base+'/native/list')
assert.equal((await (await post('/native/list',{limit:1},bearer(list))).json()).entries[0].id,entry.id)
const read=await flow('read',base+'/native/read',entry.id)
assert.equal((await post('/native/read',{id:randomUUID()},bearer(read))).status,403)
assert.equal((await post('/native/read',{id:entry.id},bearer(list))).status,403)
assert.equal((await (await post('/native/read',{id:entry.id},bearer(read))).json()).plaintext,'fixture')
const plugin=await flow('list',site+'/mcp',undefined,true)
const mcp=await post('',{jsonrpc:'2.0',id:1,method:'tools/list'},{...bearer(plugin),...proxy('/mcp')})
assert.equal(mcp.status,200);assert.ok((await mcp.json()).result.tools.length>0)
assert.equal((await post('/native/list',{},bearer(plugin))).status,403)
console.log('encrypted archive, list, bound read, wrong record and MCP separation OK')
