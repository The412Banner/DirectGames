# four ideas, each 512x512
D=dict
defs='''<defs>
<linearGradient id="bg" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#1B2440"/><stop offset="1" stop-color="#090C16"/></linearGradient>
<linearGradient id="hot" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#6366F1"/><stop offset="1" stop-color="#22D3EE"/></linearGradient>
<linearGradient id="hotd" x1="0" y1="1" x2="1" y2="0"><stop offset="0" stop-color="#6366F1"/><stop offset="1" stop-color="#22D3EE"/></linearGradient>
<linearGradient id="full" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#22D3EE"/><stop offset="1" stop-color="#4F46E5"/></linearGradient>
<linearGradient id="white" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#FFFFFF"/><stop offset="1" stop-color="#C9D6F2"/></linearGradient>
<radialGradient id="glow" cx="0.5" cy="0.5" r="0.5"><stop offset="0" stop-color="#22D3EE" stop-opacity="0.45"/><stop offset="1" stop-color="#22D3EE" stop-opacity="0"/></radialGradient>
</defs>'''
def tri(x0,y0,x1,h,r,fill):  # play triangle with round corners
    return f'<path d="M{x0},{y0-h} L{x1},{y0} L{x0},{y0+h} Z" fill="{fill}" stroke="{fill}" stroke-width="{r*2}" stroke-linejoin="round"/>'
# A: D-pad whose right arm goes forward
def A():
    w,g=46,10
    arm=lambda t:f'<path d="M210,{250-w} V146 a22,22 0 0 1 22,-22 H{280} a22,22 0 0 1 22,22 V{250-w} L256,{250-2} Z" fill="url(#white)" transform="{t}"/>'
    up=arm('rotate(0 256 256)'); left=arm('rotate(-90 256 256)'); down=arm('rotate(180 256 256)')
    right='<path d="M308,210 H352 V176 a14,14 0 0 1 23,-10.7 L463,245 a14,14 0 0 1 0,22 L375,346.700 a14,14 0 0 1 -23,-10.7 V302 H308 L262,256 Z" fill="url(#hot)"/>'
    return f'<ellipse cx="366" cy="256" rx="170" ry="170" fill="url(#glow)"/><g transform="translate(256 256) scale(1.1) translate(-291 -256)">{up}{left}{down}{right}</g>'
# B: D with a play sign as its hole, and the way straight into it
def B():
    d='M178,112 H262 C346,112 404,172 404,256 C404,340 346,400 262,400 H178 a26,26 0 0 1 -26,-26 V138 a26,26 0 0 1 26,-26 Z M228,190.500 a16,16 0 0 0 -8,14 V307.500 a16,16 0 0 0 24.300,13.700 L329,269.700 a16,16 0 0 0 0,-27.400 L244.300,190.800 a16,16 0 0 0 -16.300,-0.300 Z'
    bars=''.join(f'<rect x="{x}" y="{y}" width="{w}" height="26" rx="13" fill="#22D3EE" opacity="{o}"/>' for x,y,w,o in ((62,243,66,1),(94,190,34,.55),(94,296,34,.55)))
    return f'<path fill-rule="evenodd" fill="url(#white)" d="{d}"/>{bars}'
# C: a handheld that is all play
def C():
    body='<path d="M150,150 H362 C426,150 470,196 470,256 C470,316 426,362 362,362 H150 C86,362 42,316 42,256 C42,196 86,150 150,150 Z" fill="url(#white)"/>'
    screen='<rect x="152" y="176" width="208" height="160" rx="24" fill="#0E1426"/><path d="M226,210.500 a12,12 0 0 1 18.200,-10.300 L319,245.700 a12,12 0 0 1 0,20.600 L244.200,311.800 a12,12 0 0 1 -18.200,-10.300 Z" fill="url(#hot)"/>'
    pad='<path d="M90,220 h16 v28 h28 v16 h-28 v28 h-16 v-28 h-28 v-16 h28 Z" fill="#0E1426" transform="translate(4 0)"/>'
    keys=''.join(f'<circle cx="{x}" cy="{y}" r="11" fill="{c}"/>' for x,y,c in ((414,226,'#22D3EE'),(414,286,'#6366F1'),(386,256,'#0E1426'),(442,256,'#0E1426')))
    return f'<g transform="translate(-0 0)">{body}{screen}{pad}{keys}</g>'
# D: a D made of two forward marks on a bright ground
def E():
    return ('<path d="M150,128 H214 C224,128 233,132 240,139 L343,240 a23,23 0 0 1 0,32 L240,373 C233,380 224,384 214,384 H150 a16,16 0 0 1 -11.300,-27.300 L239,256 L138.700,155.300 A16,16 0 0 1 150,128 Z" fill="#FFFFFF"/>'
            '<path d="M286,128 C356,132 408,186 408,256 C408,326 356,380 286,384 a12,12 0 0 1 -9,-20.500 L370,270.500 a20.500,20.500 0 0 0 0,-29 L277,148.500 a12,12 0 0 1 9,-20.500 Z" fill="#FFFFFF" opacity="0.62"/>')
ICONS=[('1','Direction pad','bg',A()),('2','D and play','bg',B()),('3','Handheld','bg',C()),('4','Forward D','full',E())]
def svg(bg,body,shape='rx="116"',size=512): return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 512 512">{defs}<rect width="512" height="512" {shape} fill="url(#{bg})"/>{body}</svg>'
