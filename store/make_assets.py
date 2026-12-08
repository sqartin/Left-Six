import re, io, cairosvg
from PIL import Image, ImageDraw, ImageFont, ImageFilter
R="/home/user/RightRightRight"; RES=R+"/app/src/main/res"; OUT=R+"/store"
FONT=RES+"/font/barlow_condensed_semibold.ttf"; FONT2=RES+"/font/barlow_medium.ttf"
INK,AMBER,CREAM=(18,22,27),(245,168,0),(243,235,221)

def vd2svg(path, bg=None, size=None):
    x=open(path).read()
    vw=float(re.search(r'viewportWidth="([\d.]+)"',x).group(1)); vh=float(re.search(r'viewportHeight="([\d.]+)"',x).group(1))
    paths=re.findall(r'<path(.*?)/>',x,re.S); body=""
    for p in paths:
        a=dict(re.findall(r'android:(\w+)="([^"]*)"',p))
        body+=f'<path d="{a["pathData"]}" fill="{a.get("fillColor","none")}" fill-rule="{"evenodd" if a.get("fillType")=="evenOdd" else "nonzero"}"/>'
    bgr=f'<rect width="{vw}" height="{vh}" fill="{bg}"/>' if bg else ""
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw} {vh}" width="{vw}" height="{vh}">{bgr}{body}</svg>', vw, vh

def render(svg, w, h): return Image.open(io.BytesIO(cairosvg.svg2png(bytestring=svg.encode(), output_width=w, output_height=h))).convert("RGBA")

# 512 icon: full-bleed amber square with the launcher foreground (Play applies its own mask).
svg,_,_=vd2svg(RES+"/drawable/ic_launcher_foreground.xml", bg="#F5A800")
render(svg,512,512).convert("RGB").save(OUT+"/icon-512.png")

logo_svg,lw,lh=vd2svg(RES+"/drawable/logo_lockup.xml")
def logo(width): return render(logo_svg, width, round(width*lh/lw))

def cover(img, W, H, focus=(0.5,0.5)):
    img=img.convert("RGB"); s=max(W/img.width,H/img.height); img=img.resize((round(img.width*s),round(img.height*s)),Image.LANCZOS)
    x=round((img.width-W)*focus[0]); y=round((img.height-H)*focus[1]); return img.crop((x,y,x+W,y+H))

def shade(img, side="left", strength=0.85, reach=0.62):
    W,H=img.size; g=Image.new("L",(W,1))
    for i in range(W):
        t=i/W if side=="left" else 1-i/W
        g.putpixel((i,0), int(255*strength*max(0,1-t/reach)**1.6))
    g=g.resize((W,H)); dark=Image.new("RGB",(W,H),INK); return Image.composite(dark,img,g)

# Feature graphic 1024x500
bg=cover(Image.open(R+"/docs/screens/3d-farm_03_in_right.png"),1024,500,(0.7,0.55))
fg=shade(bg,"left",0.92,0.7); L=logo(330); fg.paste(L,(56,150),L)
d=ImageDraw.Draw(fg); f=ImageFont.truetype(FONT,38)
d.text((60,150+L.height+26),"",font=f,fill=CREAM)
fg.save(OUT+"/feature-graphic-1024x500.png")

shots=[
 ("app/build/screens/menu-showcase.png",(0.5,0.5),"Two phones. One car.","İki telefon. Tek araba.", None),
 ("docs/screens/emulator-cockpit.png",(0.5,0.5),"You drive from the cockpit","Sen kokpitten sür", None),
 ("app/build/screens/navigator-phone.png",(0.5,0.5),"Your friend reads the road","Arkadaşın yolu okusun", None),
 ("docs/screens/navigator-passenger-seat.png",(0.5,0.5),"Right seat, tablet in hand","Sağ koltuk, elde tablet", None),
 ("docs/screens/3d-farm_03_in_right.png",(0.6,0.5),"Nine stages, gravel to ice","Çakıldan buza dokuz etap", None),
 ("docs/screens/3d-night_03_village.png",(0.5,0.5),"Day, dusk or night. Rain, fog or snow","Gündüz, akşam, gece. Yağmur, sis, kar", None),
 ("docs/screens/3d-wood_08_gate_flare.png",(0.5,0.5),"Forest, coast and mountain pass","Orman, sahil ve dağ geçidi", None),
 ("docs/screens/garage.png",(0.5,0.5),"Three cars, three ways to slide","Üç araba, üç farklı sürüş", None),
]
for lang,idx in (("en",2),("tr",3)):
    for i,s in enumerate(shots,1):
        img=Image.new("RGB",(1920,1080),INK)
        img.paste(cover(Image.open(R+"/"+s[0]),1920,864,s[1]),(0,216))
        d=ImageDraw.Draw(img); f=ImageFont.truetype(FONT,92)
        d.rectangle((80,62,92,154),fill=AMBER); d.text((118,50),s[idx],font=f,fill=CREAM)
        img.save(f"{OUT}/screenshot-{lang}-{i}.png")
print("ok")
