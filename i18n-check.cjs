/* global require */
/* eslint-disable no-console */
const fs = require('fs')
const path = require('path')
const base = 'C:/Users/Admin/Desktop/feige-campus/packages/i18n/src/locales/'
const mods = ['admin','ai','common','content','course','errand','payment','social','trade','user','validation']
const langs = ['zh-CN','en-US','ja-JP','zh-TW']
console.log('Module        | zh-CN | en-US | ja-JP | zh-TW')
console.log('--------------|-------|-------|-------|------')
mods.forEach(function(m) {
    const counts = {}
    langs.forEach(function(l) {
        const p = path.join(base, l, m + '.json')
        try {
            const j = JSON.parse(fs.readFileSync(p, 'utf8'))
            const topKey = Object.keys(j)[0]
            counts[l] = topKey ? Object.keys(j[topKey]).length : 0
        } catch {
            counts[l] = 'ERR'
        }
    })
    const row = [m].concat(langs.map(function(l) { return counts[l] }))
    console.log(row.join('\t| '))
})
