(function () {
  var d = document.documentElement;
  d.classList.add('js');
  try { if (localStorage.getItem('lf-nav') === 'min') d.classList.add('nav-min'); } catch (e) {}
  document.addEventListener('DOMContentLoaded', function () {
    var body = document.body;
    var toggle = document.getElementById('nav-toggle');
    var side = document.getElementById('sidebar');
    var scrim = document.getElementById('scrim');
    var mq = window.matchMedia('(max-width: 899px)');
    function setOpen(open) {
      body.classList.toggle('nav-open', open);
      if (toggle) { toggle.setAttribute('aria-expanded', String(open)); }
      if (side && mq.matches) { if (open) { var f = side.querySelector('a'); if (f) f.focus(); } else if (toggle) { toggle.focus(); } }
    }
    if (toggle) toggle.addEventListener('click', function () { setOpen(!body.classList.contains('nav-open')); });
    if (scrim) scrim.addEventListener('click', function () { setOpen(false); });
    document.addEventListener('keydown', function (e) { if (e.key === 'Escape' && body.classList.contains('nav-open')) setOpen(false); });
    var collapse = document.getElementById('nav-collapse');
    if (collapse) {
      collapse.setAttribute('aria-pressed', String(d.classList.contains('nav-min')));
      collapse.addEventListener('click', function () {
        var min = d.classList.toggle('nav-min');
        collapse.setAttribute('aria-pressed', String(min));
        try { localStorage.setItem('lf-nav', min ? 'min' : 'max'); } catch (e) {}
      });
    }
    var um = document.getElementById('user-menu-btn'), panel = document.getElementById('user-menu');
    if (um && panel) {
      um.addEventListener('click', function () { var o = panel.hidden; panel.hidden = !o; um.setAttribute('aria-expanded', String(o)); });
      document.addEventListener('click', function (e) { if (!panel.hidden && !panel.contains(e.target) && !um.contains(e.target)) { panel.hidden = true; um.setAttribute('aria-expanded', 'false'); } });
      document.addEventListener('keydown', function (e) { if (e.key === 'Escape' && !panel.hidden) { panel.hidden = true; um.setAttribute('aria-expanded', 'false'); um.focus(); } });
    }
    // seletor de arquivo
    document.querySelectorAll('[data-file]').forEach(function (box) {
      var input = box.querySelector('input[type=file]'), name = box.querySelector('[data-file-name]'), drop = box;
      if (!input || !name) return;
      input.addEventListener('change', function () { name.textContent = input.files.length ? input.files[0].name + ' (' + Math.max(1, Math.round(input.files[0].size / 1024)) + ' KB)' : 'Nenhum arquivo selecionado'; box.classList.toggle('has-file', input.files.length > 0); });
      ['dragenter', 'dragover'].forEach(function (ev) { drop.addEventListener(ev, function (e) { e.preventDefault(); drop.classList.add('drag'); }); });
      ['dragleave', 'drop'].forEach(function (ev) { drop.addEventListener(ev, function (e) { e.preventDefault(); drop.classList.remove('drag'); }); });
      drop.addEventListener('drop', function (e) { if (e.dataTransfer && e.dataTransfer.files.length) { input.files = e.dataTransfer.files; input.dispatchEvent(new Event('change')); } });
    });
    // estado de carregamento nos formularios
    document.querySelectorAll('form[data-loading]').forEach(function (f) {
      f.addEventListener('submit', function () {
        var b = f.querySelector('button[type=submit]');
        if (b && !b.disabled) { b.setAttribute('aria-busy', 'true'); b.classList.add('loading'); var t = b.getAttribute('data-loading-text'); if (t) b.querySelector('.lbl').textContent = t; setTimeout(function () { b.disabled = true; }, 0); }
      });
    });
    // mostrar/ocultar senha
    document.querySelectorAll('[data-pw]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var input = document.getElementById(btn.getAttribute('data-pw'));
        var show = input.type === 'password';
        input.type = show ? 'text' : 'password';
        btn.setAttribute('aria-pressed', String(show));
        btn.setAttribute('aria-label', show ? 'Ocultar senha' : 'Mostrar senha');
        btn.querySelector('use').setAttribute('href', '/img/icons.svg#' + (show ? 'i-eye-off' : 'i-eye'));
      });
    });
  });
})();
