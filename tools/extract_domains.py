import re
domains=set()
for fn in ['/tmp/easylist.txt','/tmp/easyprivacy.txt']:
    for line in open(fn,encoding='utf-8',errors='ignore'):
        line=line.strip()
        m=re.match(r'^\|\|([a-z0-9][a-z0-9.-]*\.[a-z]{2,})\^',line,re.I)
        if m and '*' not in m.group(1):
            domains.add(m.group(1).lower())
# curated popup/ad networks common on embed players
extra="""popads.net popcash.net propellerads.com propellerclick.com adsterra.com adsterratech.com
exoclick.com exosrv.com juicyads.com hilltopads.net hilltopads.com admaven.com monetag.com
onclickads.net clickadu.com adcash.com twinrdengine.com tsyndicate.com trafficjunky.net
ero-advertising.com plugrush.com adnium.com clickaine.com richpush.co push.house
galaksion.com admiral.com vidverto.io outbrain.com taboola.com mgid.com revcontent.com
doubleclick.net googlesyndication.com googleadservices.com adservice.google.com
amazon-adsystem.com criteo.com criteo.net pubmatic.com rubiconproject.com openx.net
smartadserver.com adform.net yieldmo.com triplelift.com sharethrough.com teads.tv
quantserve.com scorecardresearch.com hotjar.com fullstory.com clarity.ms
onesignal.com pushwoosh.com notix.io adexchange.com bidswitch.net casalemedia.com
adnxs.com adsrvr.org moatads.com serving-sys.com flashtalking.com sizmek.com
innovid.com spotxchange.com spotx.tv springserve.com cedato.com connatix.com
anyclip.com vidible.tv lkqd.net beachfront.com freewheel.com fwcdn.com
popmyads.com popunder.net ad-maven.com clickadilla.com evadav.com rollerads.com
richads.com monetag.net yandexadexchange.net admitad.com cityads.ru
trafficstars.com trafficfactory.biz trafficshop.com ftopia.com adspyglass.com
eroadvertising.com adultadworld.com adworldmedia.com clicksor.com bidvertiser.com
infolinks.com viglink.com skimresources.com sovrn.com lijit.com gumgum.com
medianet.com yahoo.com aol.com verizonmedia.com turn.com demdex.net bluekai.com
krxd.net rlcdn.com adsafeprotected.com doubleverify.com ias.com integralads.com"""
for d in extra.split(): domains.add(d)
allow_suffixes=['ibaciu6.github.io','cinesrc.st','vidsrc.to','vidsrc.buzz','vidlink.pro','vsembed.ru','vidfast.vc','2embed.cc','flicky.host','medmedia03.wiki','cdnm.ink','vidapi.xyz','embedo.cc','yapgrid.com','nxsha.app','themoviedb.org','imdb.com','epguides.com','youtube.com','ytimg.com','googlevideo.com']
domains={d for d in domains if not any(d==a or d.endswith('.'+a) for a in allow_suffixes)}
out='/home/hatch/workspace/projects/player-app/app/src/main/assets/blocked_domains.txt'
open(out,'w').write('\n'.join(sorted(domains))+'\n')
print(len(domains))
