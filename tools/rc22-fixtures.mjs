// Node 24. Use unmodified OpenBot checkouts at v0.95.0 and android-v1.4.19 with contract deps installed.
// node tools/rc22-fixtures.mjs ../host ../upstream
import { readFileSync, writeFileSync } from 'node:fs'
import { registerHooks } from 'node:module'
import { resolve } from 'node:path'
const [host, android] = process.argv.slice(2).map(dir => resolve(dir))
const root = host + '/packages/contracts/src'
registerHooks({resolve(spec, ctx, next) {
  if (spec.startsWith('@openbot/contracts/')) return next(root + '/' + spec.slice('@openbot/contracts/'.length) + '.ts',ctx)
  try { return next(spec,ctx) } catch (e) {
    if (spec.startsWith('.') && e.code === 'ERR_MODULE_NOT_FOUND') return next(spec+'.ts',ctx)
    throw e
  }
}})
const contract = name => import(root + '/team-protocol/' + name + '.ts')
const current = await contract('current')
const { createTeamProtocolV8Event } = await contract('v8-webrtc-adapter')
const { encodeRoutineCalendarWire } = await contract('routine-calendar-v1')
const { AGENT_MESSAGES_SYNC_LOG, CONVERSATION_PAGE_META_SYNC_COLLECTION } = await contract('sync-logs')
const { encodeTeamWebRtcPayload } = await import(host + '/packages/team-client/src/webrtc-framing.ts')
// These are literal objects in the upstream tests. No execution of the test suite is needed.
function literal(file, start, end) {
  const src = readFileSync(android + '/' + file, 'utf8').split(start)[1].split(end)[0]
  return JSON.parse(src.replace(/([,{]\s*)(\w+):/g, '$1"$2":').replace(/,(\s*[}\]])/g, '$1'))
}
const scoped = key => literal('src/preload/agent-event-decoding.test.ts', 'const '+key+' = ', ' satisfies ScopedAgentEvent;').event
const { encodeTeamProtocolV8BaseCurrentEvent } = await contract('v8-base-adapter')
const wire = encodeTeamProtocolV8BaseCurrentEvent(scoped('delta'), {deltaItemType:true})
const delta = createTeamProtocolV8Event(1, JSON.parse(wire), {deltaItemType:true})
const memory = AGENT_MESSAGES_SYNC_LOG.decode(scoped('memoryChanges').snapshot.messages[0])
const partial = AGENT_MESSAGES_SYNC_LOG.decode(literal('src/backend/openbot-database.test.ts', '...settledMessages,', ',\n    ],'))
const meta = CONVERSATION_PAGE_META_SYNC_COLLECTION.decode({
  agentId:'agent-1',threadId:'thread-1',revision:2,messageCount:1,oldestAt:partial.createdAt,historyExtent:false,activeTurnId:partial.turnId
})
const compatibility = { appVersion: JSON.parse(readFileSync(host+'/package.json')).version, protocol:{minimum:1, maximum:10},
  ...current.encodeTeamCapabilitiesV10(current.teamCapabilitiesVisibleToProtocol(current.TEAM_CURRENT_CAPABILITIES,10)) }
const calendar = encodeRoutineCalendarWire({
  routines:[{id:'daily',name:'Daily',owner:{kind:'agent',agentId:'agent-1'},active:true,timezone:'UTC',schedule:{kind:'daily',time:'09:00'}}],
  runs:['failed','scheduled','scheduled'].map((status,i) => ({id:'run-'+i,routineId:'daily',status,at:'2026-12-'+(23+i)+'T09:00:00Z'}))
})
const { parseChannelCommand } = await import(root + '/ipc-chat-channels.ts')
const { encodeTeamProtocolV8WebRtcHttpRequest: request } = await contract('v8-webrtc-adapter')
const channel = parseChannelCommand({type:'send',operationId:'send-1',channelId:'room',recipientAgentId:'agent-1',
  text:'@Nova check',replyToMessageId:null,attachmentDraftIds:[]})
// openbot-database.test.ts, "pages a conversation in the order the live conversation shows it"
const queued = AGENT_MESSAGES_SYNC_LOG.decode({id:'steer',text:'steer',author:'user',turnId:'steered',
  createdAt:new Date(Date.UTC(2026,0,1,0,0,2000)).toISOString(),status:'completed',delivery:{id:'steer',status:'queued',position:1}})
const cancel = request('POST','/v1/agents/agent-1/queue/cancel',{deliveryId:queued.delivery.id})
const steer = request('POST','/v1/agents/agent-1/queue/steer',{deliveryId:queued.delivery.id, expectedTurnId:'turn-1'})
const text = JSON.stringify(compatibility)
const frames = encodeTeamWebRtcPayload(text, 16384, 42, {deflate:true})
console.log('Compatibility body bytes',Buffer.byteLength(text),'framed compressed',frames.map(f=>f.byteLength))
writeFileSync('protocol/src/test/resources/rc22-deflate.bin',Buffer.from(frames[0]))
writeFileSync('app/src/test/resources/rc22-team.json',JSON.stringify({delta,partial,meta,memory,calendar,queued,cancel,steer,channel,compatibility},null,2)+'\n')

// Validate both directions with Team's own field decoders. Synthetic IDs and
// deliberately empty account sets exercise idle states without any user data.
const { CONNECTOR_IDS, marketplaceSuggestionItemType } = await import(root + '/marketplace-suggestion-events.ts')
const { mcpSignInItemType } = await import(root + '/mcp-sign-in-events.ts')
const ids = [...CONNECTOR_IDS, 'whatsapp-agent']
const codecs = new Map()
for (const file of ['connectors', 'onepassword-connector', 'bitwarden-connector', 'password-managers',
  'routine-calendar', 'mcp-sign-in', 'sign-in-relay', 'whatsapp-connector', 'whatsapp-agent-connector', 'provider-account-code']) {
  for (const [key, map] of Object.entries(await contract(file+'-v1'))) {
    if (key.endsWith('_CODECS')) for (const [path, codec] of map) codecs.set(path, codec)
  }
}
function example(path, input, output) {
  const codec = codecs.get(path)
  const result = {path, body: codec.request(input)}
  if (output !== undefined) result.response = codec.response(200, output)
  return result
}
const idle = {state:'disconnected',error:null}
const connectors = ids.map(id => {
  const messaging = ['telegram','slack','discord'].includes(id)
  const root = '/v1/admin/' + (id === 'protonpass' ? 'password-managers' : 'connectors/'+(messaging ? 'messaging' : id)) + '/'
  const base = messaging ? {platform:id} : {}
  const read = {
    github:['status',{...idle,available:true,login:null,avatarUrl:null,userCode:null,verificationUri:null,installUrl:null,revokeUrl:null}],
    bitwarden:['status',{...idle,serverUrl:null}],
    onepassword:['status',{...idle,vaultNames:[],loginCount:null}],
    protonpass:['list',{managers:[{...idle,manager:id,step:null,methods:['browser'],signInUrl:null,vaultNames:[],loginCount:null,expiresAt:null,errorCode:null}]}],
    whatsapp:['overview',{connections:[],accounts:[]}]
  }[id] ?? ['overview',{connections:[]}]
  const fields = {
    github:{}, bitwarden:{serverUrl:'https://example.invalid',clientId:'test',clientSecret:'test',masterPassword:'test'},
    onepassword:{token:'test'}, protonpass:{method:{kind:'browser'}},
    whatsapp:{method:'code',phoneNumber:'+12025550123',ownNumber:false}, 'whatsapp-agent':{token:'test',agentId:'bot'}
  }[id] ?? {place:id === 'telegram' ? 'direct' : null}
  const action = id === 'whatsapp' ? 'link/start' : 'connect'
  return {id, fields, action, read:example(root+read[0],base,read[1]),
    start:example(root+action,{...base,...(id === 'protonpass' ? {manager:id} : {}),...fields})}
})
const cards = [...ids,'gmail','linear'].map(appId => marketplaceSuggestionItemType({appId}))
cards.push(mcpSignInItemType({mcpServerId:'linear'}))
const messages = cards.map((itemType,i) => AGENT_MESSAGES_SYNC_LOG.decode({id:'card-'+i,turnId:'turn-1',author:'system',
  source:'system',status:'completed',text:'Connect',createdAt:partial.createdAt,itemType}))
const providers = ['codex','claude','antigravity'].map(provider => {
  const root = '/v1/admin/providers/accounts/code/'
  const accountId = 'a0123456789abcdef'
  const start = {kind:'link',verificationUrl:'https://example.invalid/login',expiresAt:123456789}
  return {provider, start:example(root+'start',{provider,accountId:null},{accountId,start}),
    pending:example(root+'status',{provider,accountId},{result:null}),
    done:example(root+'status',{provider,accountId},{result:{error:null}})}
})
const { MCP_ROUTES, mcpRequest, mcpResponse } = await contract('mcp-v1')
const config = {id:'linear',name:'Linear',transport:'http',enabled:true,command:'',args:[],env:[],
  envPassthrough:[],workingDirectory:'',url:'https://example.invalid/mcp',headers:[]}
const mcp = {
  list:{path:MCP_ROUTES.list, response:mcpResponse(MCP_ROUTES.list,200,[config])},
  test:{path:MCP_ROUTES.test,body:mcpRequest(MCP_ROUTES.test,{config}),
    response:mcpResponse(MCP_ROUTES.test,200,{toolCount:4,error:null})},
  denied:{path:MCP_ROUTES.test,body:mcpRequest(MCP_ROUTES.test,{config}),
    response:mcpResponse(MCP_ROUTES.test,200,{toolCount:0,error:'401 Unauthorized'})}
}
writeFileSync('app/src/test/resources/rc22-integrations.json',JSON.stringify({connectors,messages,providers,mcp},null,2)+'\n')

// Additional route examples for reviewers. These are host validations, not recordings of a session.
const { channelRequest, CHANNEL_ROUTES } = await contract('channels-v1')
const relay = '/v1/admin/sign-in-relay/'
const flow = {flowId:'flow-1'}
const waiting = {authorizeUrl:'https://example.invalid/oauth',callback:null,result:null}
const baseRequest = (path, body) => ({path,body:request('POST',path,body)})
const examples = [
  baseRequest('/v1/agents/agent-1/messages',{text:'Hello',replyToMessageId:null,attachmentDraftIds:[],clientMessageId:'send-1'}),
  baseRequest('/v1/agents/agent-1/interrupt',{turnId:'turn-1'}),
  {path:CHANNEL_ROUTES.command, body:channelRequest(CHANNEL_ROUTES.command,channel)},
  {path:CHANNEL_ROUTES.command, body:channelRequest(CHANNEL_ROUTES.command,
    {type:'stop',channelId:'room',operationId:'stop-1',taskId:'task-1',recipientAgentId:null})},
  example('/v1/routine-calendar',{from:'2026-12-23T00:00:00.000Z',to:'2026-12-25T00:00:00.000Z',upcomingRunLimit:20},calendar),
  example('/v1/admin/mcp-servers/sign-ins',{},[{mcpServerId:'linear',signedIn:true}]),
  example(relay+'mcp/start',{config},{...flow,expiresAt:123456789}),
  example(relay+'status',flow,waiting),
  example(relay+'complete',{...flow,query:'code=test&state=test'},{...waiting,authorizeUrl:null,result:{error:null,toolCount:4}}),
  example(relay+'cancel',flow,{}),
  ...['slack','discord'].map(platform=>example('/v1/admin/connectors/messaging/complete',
    {platform,nonce:'test',grant:'test'},{accepted:true})),
  example('/v1/admin/connectors/whatsapp/link/state',{})
]
writeFileSync('docs/RC22-WIRE.json',JSON.stringify(examples,null,2)+'\n')
