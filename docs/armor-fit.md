# Muscle forms: armor-fit checklist

Any form that changes the player silhouette ships with armor fit. Use the shared
ColossusAutoArmor renderer for Forge humanoid armor instead of rescaling textures
or writing a separate renderer for each outfit. Add a form fit alongside its body
profile; apply it in the worn armor hook and use the same fit for visible sleeves
in first person. Preserve the armor's textures, color, enchantment and wear
stages. Do not change stats, slots or the untransformed player's fit.

Check vanilla armor and another character's outfit, with both Classic and Slim
player models. Check all four slots, including mixed sets, then check first-person
sleeves and removing armor / leaving the form. For outfits with their own
non-humanoid renderer, test separately and add an adapter where needed.
