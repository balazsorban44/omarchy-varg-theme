-- Varg: ember on the focused window, surface line on the rest. Square corners
-- come from the user's looknfeel (rounding = 0).
local active_border_color = "rgb(ff5a36)"
local inactive_border_color = "rgb(2f2722)"

hl.config({
  general = {
    col = {
      active_border = active_border_color,
      inactive_border = inactive_border_color,
    }
  },

  group = {
    col = {
      border_active = active_border_color,
      border_inactive = inactive_border_color,
    },
  },
})

-- The rune cursor's rings and fire move their own surfaces: no layer animation.
hl.layer_rule({ match = { namespace = "rune-cursor.*" }, no_anim = true })
