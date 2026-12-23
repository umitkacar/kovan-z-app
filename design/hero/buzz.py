"""A thin line across the page with two small bees that fly along it and buzz. SVG with SMIL, so GitHub plays it in an <img>."""
import sys
word = sys.argv[1] if len(sys.argv) > 1 else 'bzz'
out = sys.argv[2]
bee = '''<g>
  <ellipse cx="0" cy="0" rx="11" ry="7.5" fill="#F0B73A"/>
  <path d="M-4 -7 Q-2 0 -4 7 M2 -7.3 Q4 0 2 7.3" stroke="#3B2212" stroke-width="2.6" fill="none"/>
  <circle cx="11" cy="-1" r="5.6" fill="#3B2212"/><circle cx="13" cy="-2.6" r="1.4" fill="#fff"/>
  <path d="M-11 0 L-15 0" stroke="#3B2212" stroke-width="2" stroke-linecap="round"/>
  <ellipse cx="-1" cy="-11" rx="7" ry="4.2" fill="#DDE6F2" fill-opacity=".85" stroke="#8FA3C0" stroke-width=".8">
    <animateTransform attributeName="transform" type="rotate" values="-18 -1 -7;18 -1 -7;-18 -1 -7" dur="0.09s" repeatCount="indefinite"/></ellipse>
</g>'''
svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 900 70" width="900" height="70">
<path id="p" d="M-40 40 C 120 0, 220 70, 360 38 S 600 10, 740 40 S 900 60, 960 30" fill="none" stroke="#E8A33A" stroke-opacity=".45" stroke-width="2" stroke-dasharray="2 9" stroke-linecap="round"/>
<g>{bee}<animateMotion dur="7s" repeatCount="indefinite" rotate="auto"><mpath href="#p"/></animateMotion></g>
<g transform="scale(.8)">{bee}<animateMotion dur="7s" begin="-3.2s" repeatCount="indefinite" rotate="auto"><mpath href="#p"/></animateMotion></g>
<text font-family="ui-rounded, 'SF Pro Rounded', system-ui, sans-serif" font-size="15" font-weight="700" fill="#C77D00" opacity="0">
  {word}<animateMotion dur="7s" begin="-0.4s" repeatCount="indefinite"><mpath href="#p"/></animateMotion>
  <animate attributeName="opacity" values="0;.9;0;0" keyTimes="0;.08;.18;1" dur="1.75s" repeatCount="indefinite"/></text>
</svg>'''
open(out, 'w').write(svg)
