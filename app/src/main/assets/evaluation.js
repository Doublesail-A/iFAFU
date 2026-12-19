// No JS bridge. The school owns view state, validation, timers and postbacks.
(function (command, payload) {
    function text(node) {
        return ((node && node.textContent) || '').replace(/\s+/g, ' ').trim();
    }
    function list(nodes) { return Array.prototype.slice.call(nodes); }
    var form = document.querySelector('form');
    var problem = {error: '未识别到可填写的评教表，请检查登录状态和评教开放时间。'};
    if (!form) return problem;
    var course = form.querySelector('select[name="pjkc"]');
    var save = form.querySelector('input[name="Button1"]');
    var finish = form.querySelector('input[name="Button2"]');
    var note = form.querySelector('textarea[name="pjxx"],textarea[name="txt_pjxx"]');
    var grid = form.querySelector('#DataGrid1,#Datagrid1');
    var legacy = !!payload.legacy;
    if (legacy === !!course) return problem;
    var courses = legacy ? [] : list(course.options).filter(function (option) {
        return option.value && !option.disabled;
    }).map(function (option) { return { id: option.value, title: text(option) }; });
    if (!legacy && !course.value && command === 'read') return {current: '', courses: courses};
    var ready = !legacy && !!finish && !finish.disabled &&
        /提交/.test(finish.value.replace(/\s/g, '')) && !/先完成|未完成/.test(finish.value);
    if ((!grid || !save) && command !== 'select') return problem;
    var controls = [], items = [], seen = Object.create(null);
    var header = grid && grid.rows[0];
    var inputs = command === 'select' ? [] : list(grid.querySelectorAll(legacy ? 'input[type="radio"][name]' : 'select[name]'));
    inputs.forEach(function (el) {
        if (seen[el.name]) return;
        seen[el.name] = true;
        var label, choices, value, group;
        if (legacy) {
            group = inputs.filter(function (r) { return r.name === el.name; });
            label = text(document.getElementById(el.id.replace(/_rb_\d+$/i, '_lbl_pjnr')));
            choices = group.map(function (radio) {
                return { value: radio.value, label: text(radio.parentElement.querySelector('label')) || radio.value };
            });
            value = (group.filter(function (radio) { return radio.checked; })[0] || {}).value || '';
        } else {
            var cell = el.closest('td'), tr = el.closest('tr');
            if (!tr) return;
            var cells = list(tr.cells).filter(function (c) {
                return !c.querySelector('select,input,textarea') && !/^[\d.、% ]*$/.test(text(c));
            });
            label = text(tr.querySelector('td.FFF,[id$="lbl_pjnr"]')) ||
                text(cells.sort(function (a, b) { return text(b).length - text(a).length; })[0]);
            if (tr.querySelectorAll('select[name]').length > 1 && cell && header) {
                var teacher = text(header.cells[cell.cellIndex]);
                if (teacher) label = teacher + ' · ' + label;
            }
            choices = list(el.options).filter(function (o) { return o.value.trim() && !o.disabled; })
                .map(function (o) { return { value: o.value, label: text(o) || o.value }; });
            value = el.value;
        }
        controls.push(group || el);
        items.push({key: el.name, title: label || '评价项目 ' + (items.length + 1), choices: choices, value: value});
    });
    if (command !== 'select' && (!items.length || items.some(function (item) {
        return item.choices.length < 2 || !(legacy ? /^Datagrid1[:$].*[:$]rb$/i : /^DataGrid1[:$].*[:$]JS\d+$/i).test(item.key);
    }))) return problem;
    var state = {
        current: legacy ? payload.target : course.value, courses: courses, items: items,
        ready: ready, note: note ? note.value : null
    };
    if (command === 'read') return state;
    var action = document.createElement('a');
    action.href = form.action || location.href;
    if (action.origin !== location.origin || action.pathname !== location.pathname ||
        new URL(action.href).searchParams.get('xh') !== new URL(location.href).searchParams.get('xh'))
        return {error: '评教表单地址已变化，请重新进入。'};
    if (command === 'select') {
        if (legacy || course.disabled || !course.onchange ||
            !courses.some(function (c) { return c.id === payload.target; }))
            return {error: '课程列表有变化，请重新读取。'};
        course.value = payload.target;
        course.dispatchEvent(new Event('change', {bubbles: true}));
        return {sent: true};
    }
    // Check names, wording, options, prior values and notes before touching any field.
    if (payload.target !== state.current || !payload.items || payload.items.length !== items.length ||
        payload.beforeNote !== state.note || items.some(function (item, i) {
            var old = payload.items[i];
            return !old || old.key !== item.key || old.title !== item.title || old.value !== item.value ||
                old.choices.length !== item.choices.length || item.choices.some(function (c, k) {
                    return c.label !== old.choices[k].label || c.value !== old.choices[k].value;
                });
        })) return {error: '课程或评分已变化，请重新核对。'};
    if (command === 'submit') {
        if (!ready || items.some(function (item) { return !item.value; }))
            return {error: '教务系统尚未开放提交。'};
        finish.click();
        return {sent: true};
    }
    if (command !== 'save') return problem;
    if (save.disabled) return {wait: true};
    if (!(legacy ? /提交/ : /保存/).test(save.value.replace(/\s/g, ''))) return problem;
    if (!payload.values || payload.values.length !== items.length ||
        items.every(function (item, i) { return item.choices[0].value === payload.values[i]; }) ||
        items.some(function (item, i) {
            var k = item.choices.map(function (c) { return c.value; }).indexOf(payload.values[i]);
            return k < 0 || (legacy ? controls[i][k] : controls[i]).disabled;
        })) return {error: '请检查评分，所有项目都需要作答且不能全选 A。'};
    if (note && note.value !== payload.note && (note.disabled || note.readOnly))
        return {error: '当前课程的文字意见不可修改。'};
    controls.forEach(function (control, i) {
        if (items[i].value === payload.values[i]) return;
        if (legacy) {
            control.filter(function (r) { return r.value === payload.values[i]; })[0].click();
        } else {
            control.value = payload.values[i];
            control.dispatchEvent(new Event('change', {bubbles: true}));
        }
    });
    if (note && note.value !== payload.note) {
        note.value = payload.note;
        note.dispatchEvent(new Event('input', {bubbles: true}));
        note.dispatchEvent(new Event('change', {bubbles: true}));
    }
    if (controls.some(function (control, i) {
        return legacy ? !control.some(function (r) { return r.checked && r.value === payload.values[i]; }) :
            control.value !== payload.values[i];
    })) return {error: '部分项目未正确填入，请重新读取。'};
    save.click();
    return {sent: true};
})
