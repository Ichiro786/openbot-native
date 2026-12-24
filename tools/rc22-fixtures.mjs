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
