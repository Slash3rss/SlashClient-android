# Stacks screenshots into one picture: python tools/shots.py out.png a.png b.png ...
import sys
from PIL import Image
im=[Image.open(f).convert('RGB') for f in sys.argv[2:]]; im=[i.resize((1000,i.height*1000//i.width)) for i in im]
o=Image.new('RGB',(1000,sum(i.height for i in im))); y=0
for i in im: o.paste(i,(0,y)); y+=i.height
o.save(sys.argv[1])
