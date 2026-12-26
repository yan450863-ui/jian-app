const field = document.querySelector('textarea')
field.oninput = () => {
  document.querySelector('#chars').textContent = Array.from(field.value.replace(/\s/g, '')).length
  document.querySelector('#lines').textContent = field.value.split(/\n/).filter(s => s.trim()).length
}
