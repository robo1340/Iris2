"""Draws docs/link_results.png from the simulator output kept in docs/results/."""
import os
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

here = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'docs')
INK, MUTED, GRID, BG = '#0b0b0b', '#52514e', '#e1e0d9', '#fcfcfb'
SERIES = [('Iris 1', 'OLD', '#898781'), ('Fast', 'FAST', '#eda100'), ('Medium', 'MEDIUM', '#1baf7a'), ('Slow', 'SLOW', '#2a78d6')]
PANELS = [('0', 'Standing still'), ('2', 'Walking'), ('25', 'Driving')]

data = {}
for line in open(os.path.join(here, 'results', 'link.txt')):
	head, tail = line.split('|')
	_, mode, _, fd = head.split()[:4]
	for part in tail.split(' ')[1:]:
		if part.endswith(':'):
			cnr = float(part[:-1])
		elif '/' in part:
			data.setdefault((mode, fd), []).append((cnr, float(part.split('/')[2])))
for line in open(os.path.join(here, 'results', 'iris1.txt')):
	fd, cnr, total, _, _, ok = line.split()
	data.setdefault(('OLD', fd), []).append((float(cnr), 100 * int(ok) / int(total)))

plt.rcParams['font.family'] = ['Roboto', 'DejaVu Sans']
fig, axes = plt.subplots(1, 3, figsize=(12, 4.6), sharey=True, facecolor=BG)
for ax, (fd, title) in zip(axes, PANELS):
	ax.set_facecolor(BG)
	for label, key, color in SERIES:
		pts = sorted(data[(key, fd)])
		ax.plot([p[0] for p in pts], [p[1] for p in pts], color=color, lw=2.2, label=label, solid_capstyle='round')
	ax.set_title(title, loc='left', fontsize=13, color=INK, fontweight='bold')
	ax.set_xlim(0, 10 if fd == '0' else 26)
	ax.set_ylim(0, 102)
	ax.grid(axis='y', color=GRID, lw=0.8)
	ax.tick_params(colors=MUTED, length=0, labelsize=10)
	for s in ('top', 'right', 'left'):
		ax.spines[s].set_visible(False)
	ax.spines['bottom'].set_color('#c3c2b7')
	ax.set_xlabel('Radio signal above noise (dB)', color=MUTED, fontsize=10.5)
axes[0].set_yticks([0, 25, 50, 75, 100], ['0%', '25%', '50%', '75%', '100%'])
fig.suptitle('Messages that arrive on the first try', x=0.045, y=0.985, ha='left', fontsize=16, fontweight='bold', color=INK)
fig.legend(*axes[0].get_legend_handles_labels(), loc='upper right', bbox_to_anchor=(0.985, 0.985), ncol=4, frameon=False, fontsize=11, labelcolor=INK)
fig.text(0.045, 0.015, '60 byte messages, 300 per point, simulated narrow-band FM radio. Iris 1 is the original Python code run on the same channel.', color=MUTED, fontsize=9.5)
fig.subplots_adjust(left=0.045, right=0.985, top=0.80, bottom=0.18, wspace=0.08)
fig.savefig(os.path.join(here, 'link_results.png'), dpi=150)
