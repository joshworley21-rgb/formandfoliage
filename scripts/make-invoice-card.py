# Draws the invoice link preview picture (needs: pip install cairocffi, and the Inter font).
import cairocffi as cairo, base64, sys
W,H=1200,630
s=cairo.ImageSurface(cairo.FORMAT_RGB24,W,H); c=cairo.Context(s)
c.set_source_rgb(0x1d/255,0x2a/255,0x23/255); c.paint()
def hexc(h): return tuple(int(h[i:i+2],16)/255 for i in (1,3,5))
# leaf
c.save(); c.translate(96,120); c.scale(4.2,4.2)
c.set_source_rgb(*hexc("#9cc58a")); c.set_line_width(2); c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
c.move_to(12,21); c.curve_to(12,15,15,10,21,8); c.curve_to(20,15,17,19,12,21); c.close_path(); c.stroke()
c.move_to(12,21); c.curve_to(12,17,10,13,5,11); c.curve_to(6,16,8,19,12,21); c.close_path(); c.stroke()
c.restore()
def text(t,x,y,size,col,weight=cairo.FONT_WEIGHT_BOLD,spacing=0):
    c.select_font_face("Inter",cairo.FONT_SLANT_NORMAL,weight); c.set_font_size(size); c.set_source_rgb(*hexc(col))
    if not spacing: c.move_to(x,y); c.show_text(t); return
    for ch in t:
        c.move_to(x,y); c.show_text(ch); x+=c.text_extents(ch)[4]+spacing
text("JW Garden Services",96,330,92,"#ffffff")
text("Gardeners in Aylesbury since 2017",98,400,38,"#a9bcb0",cairo.FONT_WEIGHT_NORMAL)
c.set_source_rgb(*hexc("#2f4036")); c.rectangle(96,470,1008,2); c.fill()
text("INVOICE",98,548,34,"#9cc58a",spacing=6)
# Then save as a 64-colour PNG and base64 it into supabase/functions/invoice-view/card.ts.
s.write_to_png(sys.argv[1] if len(sys.argv) > 1 else "card.png")
