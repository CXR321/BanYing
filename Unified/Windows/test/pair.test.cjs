const test=require('node:test')
const assert=require('node:assert/strict')
const {unicast,discoverable}=require('../pair.cjs')
const campus={wifi:[{family:'IPv4',address:'203.0.113.10',netmask:'255.255.255.0',internal:false}]}
test('public campus IPv4 is accepted manually, discovered only on connected subnet',()=>{
 assert.ok(discoverable('203.0.113.11',campus))
 assert.ok(!discoverable('198.51.100.8',campus))
 assert.ok(unicast('198.51.100.8'))
 assert.ok(!discoverable('203.0.113.10',campus))
})
test('retain private PICO peers and exclude invalid destinations',()=>{
 for(const ip of ['192.168.137.9','172.16.1.5','10.0.0.3'])assert.ok(discoverable(ip,{}))
 for(const ip of ['127.0.0.1','0.0.0.0','255.255.255.255','224.0.0.1','1.1.1.256','host','::1'])assert.ok(!unicast(ip))
})
